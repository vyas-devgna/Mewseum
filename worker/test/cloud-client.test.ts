import 'fake-indexeddb/auto';
import test from 'node:test';
import assert from 'node:assert/strict';
import { API_URL, createVault, deleteVault, getVault, recoverVault, syncMetadata, metadataSnapshot } from '../../src/cloud.ts';
import { getDatabase } from '../../src/lib/db.ts';
import type { LibrarySnapshot, PhotoRecord } from '../../src/types.ts';

Object.defineProperty(globalThis, 'window', { value: { setTimeout, clearTimeout }, configurable: true });

const id = '11111111-1111-4111-8111-111111111111';
const key = 'mew_v1.' + id + '.' + 'a'.repeat(64); // Unit-test fixture only.
const snapshot: LibrarySnapshot = {
  photos: [{ id: 'local-photo', original: new Blob(['original bytes']), preview: new Blob(['preview bytes']), caption: 'Mochi', tags: ['loaf'] } as PhotoRecord],
  cats: [], collections: [],
};
const reply = (value: unknown, status = 200) => new Response(JSON.stringify(value), { status, headers: { 'Content-Type': 'application/json' } });

test('metadata sync excludes image bytes and recovery credentials', () => {
  const metadata = metadataSnapshot(snapshot);
  assert.equal('original' in metadata.photos[0], false);
  assert.equal('preview' in metadata.photos[0], false);
  assert.equal(metadata.photos[0].caption, 'Mochi');
  assert.equal(snapshot.photos[0].original.size, 14);
});

test('client sends bearer keys only in auth headers, protects conflict revisions, and clears connections only after deletion', async () => {
  const db = await getDatabase();
  await db.clear('settings');
  await db.put('photos', snapshot.photos[0]);
  const originalFetch = globalThis.fetch;
  const captured: { url: string; body?: string; key?: string | null }[] = [];
  let deleteFails = true;
  let saved = false;
  globalThis.fetch = async (url, init) => {
    const path = new URL(String(url)).pathname;
    const headers = new Headers(init?.headers);
    captured.push({ url: String(url), body: init?.body as string | undefined, key: headers.get('Authorization') });
    if (path === '/v1/vaults') return reply({ vaultId: id, recoveryKey: key, revision: 0 }, 201);
    if (path === '/v1/library') {
      const body = JSON.parse(init?.body as string);
      assert.equal(body.snapshot.photos[0].original, undefined);
      assert.equal(body.snapshot.photos[0].preview, undefined);
      if (saved) return reply({ error: { code: 'revision_conflict', message: 'Cloud metadata changed.' } }, 409);
      saved = true;
      return reply({ revision: 1, synced: true, originalsBackedUp: false });
    }
    if (path === '/v1/vault' && init?.method === 'DELETE') {
      return deleteFails ? reply({ error: { code: 'server_error', message: 'Temporary error.' } }, 503) : reply({ deleted: true, localCollectionUnchanged: true });
    }
    throw new Error('Unexpected unit-test request');
  };
  try {
    const connected = await createVault();
    assert.equal(connected.revision, 0);
    const repeated = await createVault();
    assert.equal(repeated.vaultId, id); assert.equal(captured.length, 1);
    const synced = await syncMetadata(snapshot);
    assert.equal(synced.revision, 1); assert.equal((await getVault())?.revision, 1);
    await assert.rejects(() => syncMetadata(snapshot), (error: unknown) => (error as { code: string }).code === 'revision_conflict');
    assert.equal((await getVault())?.revision, 1);
    assert.ok(captured.every(request => !request.url.includes(key) && !request.body?.includes(key)));
    assert.equal(captured[1].key, 'Bearer ' + key);
    await assert.rejects(() => deleteVault());
    assert.equal((await getVault())?.vaultId, id);
    deleteFails = false;
    await deleteVault();
    assert.equal(await getVault(), undefined);
    assert.ok(await db.get('photos', 'local-photo'));
    assert.ok(captured.every(request => request.url.startsWith(API_URL)));
  } finally { globalThis.fetch = originalFetch; await db.clear('settings'); }
});

test('recovery validates the existing vault without downloading or replacing local pictures', async () => {
  const db = await getDatabase();
  await db.clear('settings');
  const originalFetch = globalThis.fetch;
  let valid = false;
  let calls = 0;
  globalThis.fetch = async (url, init) => {
    calls++;
    assert.equal(new URL(String(url)).pathname, '/v1/vault');
    assert.equal(init?.body, undefined);
    assert.equal(new Headers(init?.headers).get('Authorization'), 'Bearer ' + key);
    return valid
      ? reply({ vaultId: id, revision: 7, createdAt: '2026-12-04T00:00:00.000Z' })
      : reply({ error: { code: 'unauthorized', message: 'Invalid recovery key.' } }, 401);
  };
  try {
    await assert.rejects(() => recoverVault('bad key'));
    assert.equal(calls, 0);
    await assert.rejects(() => recoverVault(key));
    assert.equal(await getVault(), undefined);
    valid = true;
    assert.equal((await recoverVault(' ' + key + ' ')).revision, 7);
    assert.equal((await getVault())?.revision, 7);
    assert.ok(await db.get('photos', 'local-photo'));
  } finally { globalThis.fetch = originalFetch; await db.clear('settings'); }
});

