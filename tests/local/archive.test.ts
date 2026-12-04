import 'fake-indexeddb/auto';
import { IDBFactory } from 'fake-indexeddb';
import { beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { unzipSync, strFromU8 } from 'fflate';
import { closeDatabase, getDatabase, setPreference } from '../../src/lib/db';
import { createCat, createCollection, importFiles, loadLibrary, updatePhoto } from '../../src/lib/library';
import { exportArchive, restoreArchive } from '../../src/lib/archive';

const PNG = Uint8Array.from(Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGM4UhMEAAOaAZNcRv6mAAAAAElFTkSuQmCC', 'base64'));
const image = (marker: number, padding = 0) => new File([PNG, new Uint8Array([marker]), new Uint8Array(padding)], `cat-${marker}.png`, { type: 'image/png' });

beforeEach(async () => {
  await closeDatabase();
  globalThis.indexedDB = new IDBFactory();
});

test('a selected archive contains only chosen originals and sanitized relevant relationships', async () => {
  const [selected, other, unrelated] = (await importFiles([image(1), image(2), image(3)])).imported;
  const cat = await createCat({ name: 'Mochi', coverPhotoId: other.id });
  const otherCat = await createCat({ name: 'Miso', coverPhotoId: unrelated.id });
  const coverCat = await createCat({ name: 'Cover cat', coverPhotoId: selected.id });
  await updatePhoto(selected.id, { catIds: [cat.id], tags: ['loaf'] });
  await updatePhoto(other.id, { catIds: [cat.id], tags: ['loaf'] });
  await updatePhoto(unrelated.id, { catIds: [otherCat.id], tags: ['sleeping'] });
  const album = await createCollection({ name: 'My album', photoIds: [selected.id, other.id], excludedPhotoIds: [unrelated.id] });
  const smart = await createCollection({ name: 'Loaves', rule: { tags: ['loaf'], catIds: [cat.id] }, excludedPhotoIds: [other.id] });
  await createCollection({ name: 'Unrelated', photoIds: [unrelated.id] });
  const broken = await createCollection({ name: 'Broken identity rule', photoIds: [selected.id], rule: { catIds: ['missing-cat'] } });
  await setPreference('vault-recovery-key', 'private-do-not-export');

  const archive = await exportArchive({ photoIds: [selected.id, selected.id] });
  const entries = unzipSync(new Uint8Array(await archive.arrayBuffer()));
  const manifestText = strFromU8(entries['manifest.json']);
  const manifest = JSON.parse(manifestText);
  assert.equal(Object.keys(entries).length, 2);
  assert.deepEqual(manifest.photos.map((item: { id: string }) => item.id), [selected.id]);
  assert.deepEqual(new Uint8Array(entries[manifest.photos[0].originalPath]), new Uint8Array(await selected.original.arrayBuffer()));
  assert.deepEqual(manifest.cats.map((item: { id: string }) => item.id).sort(), [cat.id, coverCat.id].sort());
  assert.equal(manifest.cats.find((item: { id: string }) => item.id === cat.id).coverPhotoId, undefined);
  assert.equal(manifest.cats.find((item: { id: string }) => item.id === coverCat.id).coverPhotoId, selected.id);
  assert.deepEqual(manifest.collections.map((item: { id: string }) => item.id).sort(), [album.id, smart.id, broken.id].sort());
  assert.deepEqual(manifest.collections.find((item: { id: string }) => item.id === album.id).photoIds, [selected.id]);
  assert.deepEqual(manifest.collections.find((item: { id: string }) => item.id === smart.id).excludedPhotoIds, []);
  assert.deepEqual(manifest.collections.find((item: { id: string }) => item.id === smart.id).rule.catIds, [cat.id]);
  assert.equal(manifest.collections.find((item: { id: string }) => item.id === broken.id).rule, undefined);
  assert.deepEqual(manifest.collections.find((item: { id: string }) => item.id === broken.id).photoIds, [selected.id]);
  assert.doesNotMatch(manifestText, /private-do-not-export/);
  assert.doesNotMatch(manifestText, new RegExp(unrelated.id));

  const full = unzipSync(new Uint8Array(await (await exportArchive()).arrayBuffer()));
  assert.equal(JSON.parse(strFromU8(full['manifest.json'])).photos.length, 3);
  const db = await getDatabase();
  await Promise.all([db.clear('photos'), db.clear('cats'), db.clear('collections')]);
  assert.deepEqual(await restoreArchive(archive), { imported: 1, duplicates: 0, cats: 2, collections: 3 });
  assert.equal((await loadLibrary()).photos[0].hash, selected.hash);
});

test('selected exports reject empty or stale selections without changing originals', async () => {
  const photo = (await importFiles([image(1)])).imported[0];
  await assert.rejects(exportArchive({ photoIds: [] }), /at least one/);
  await assert.rejects(exportArchive({ photoIds: [photo.id, 'missing-photo'] }), /no longer available/);
  assert.equal((await loadLibrary()).photos.length, 1);
});

test('ZIP export streams originals without calling whole-original arrayBuffer', async (t) => {
  const file = image(1, 256 * 1024);
  const photo = (await importFiles([file])).imported[0];
  const originalArrayBuffer = Blob.prototype.arrayBuffer;
  const originalStream = Blob.prototype.stream;
  let streams = 0;
  t.mock.method(Blob.prototype, 'arrayBuffer', async () => { throw new Error('Whole-file arrayBuffer was used during export'); });
  t.mock.method(Blob.prototype, 'stream', function (this: Blob) {
    streams++;
    return originalStream.call(this);
  });
  const progress: number[][] = [];
  const archive = await exportArchive({ photoIds: [photo.id], onProgress: (done, total) => progress.push([done, total]) });
  assert.equal(streams, 1);
  assert.deepEqual(progress, [[1, 1]]);
  const entries = unzipSync(new Uint8Array(await originalArrayBuffer.call(archive)));
  const manifest = JSON.parse(strFromU8(entries['manifest.json']));
  assert.deepEqual(entries[manifest.photos[0].originalPath], new Uint8Array(await originalArrayBuffer.call(file)));
});

test('a failed source stream rejects the ZIP and releases its reader without touching the library', async (t) => {
  const photo = (await importFiles([image(1)])).imported[0];
  let source: ReadableStream<Uint8Array> | undefined;
  t.mock.method(Blob.prototype, 'stream', () => {
    source = new ReadableStream<Uint8Array>({ pull(controller) { controller.error(new Error('Original read interrupted')); } });
    return source;
  });
  await assert.rejects(exportArchive({ photoIds: [photo.id] }), /Original read interrupted/);
  assert.equal(source?.locked, false);
  assert.equal((await loadLibrary()).photos[0].hash, photo.hash);
});
