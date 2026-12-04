import test from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { readFile } from 'node:fs/promises';
// Regression coverage for the archived, undeployed v0 vault implementation.
import worker, { LIMITS, sha256, parseSuggestion, validateSnapshot, readBounded } from '../archive/legacy-vault.mjs';

const schema = await readFile(new URL('../migrations/0001_initial.sql', import.meta.url), 'utf8');
const PNG = Uint8Array.from([137, 80, 78, 71, 13, 10, 26, 10, 1, 2, 3, 4]);
const empty = () => ({ photos: [], cats: [], collections: [] });

class D1 {
  constructor() { this.sql = new DatabaseSync(':memory:'); this.sql.exec(schema); }
  prepare(sql) {
    const database = this.sql;
    const statement = {
      values: [],
      bind(...values) { this.values = values; return this; },
      async first() { return database.prepare(sql).get(...this.values) ?? null; },
      async all() { return { results: database.prepare(sql).all(...this.values) }; },
      async run() { return { success: true, meta: database.prepare(sql).run(...this.values) }; },
      execute() { return { success: true, results: database.prepare(sql).all(...this.values) }; },
    };
    return statement;
  }
  async batch(statements) {
    this.sql.exec('BEGIN');
    try { const results = statements.map(s => s.execute()); this.sql.exec('COMMIT'); return results; }
    catch (error) { this.sql.exec('ROLLBACK'); throw error; }
  }
}
class R2 {
  objects = new Map();
  async put(key, bytes, options) {
    assert.ok(options.sha256 instanceof ArrayBuffer);
    assert.equal(await sha256(bytes), Buffer.from(options.sha256).toString('hex'));
    this.objects.set(key, bytes.slice());
  }
  async head(key) { return this.objects.has(key) ? { size: this.objects.get(key).length } : null; }
  async get(key) { return this.objects.has(key) ? { body: new Blob([this.objects.get(key)]).stream() } : null; }
  async delete(keys) { for (const key of Array.isArray(keys) ? keys : [keys]) this.objects.delete(key); }
}
function environment(extra = {}) {
  return { DB: new D1(), RATE_LIMIT_SALT: 'unit-test-only-not-a-production-secret', ALLOWED_ORIGINS: 'https://vyas-devgna.github.io', ALLOW_LOCALHOST: 'true', ...extra };
}
function request(env, path, options = {}) {
  const { key, body, raw, ...init } = options;
  const headers = new Headers(init.headers || {});
  if (key) headers.set('Authorization', 'Bearer ' + key);
  if (body !== undefined) headers.set('Content-Type', 'application/json');
  if (!headers.has('CF-Connecting-IP')) headers.set('CF-Connecting-IP', '198.51.100.1');
  return worker.fetch(new Request('https://api.example.test' + path, { ...init, headers, body: body === undefined ? raw : JSON.stringify(body) }), env, {});
}
async function vault(env, ip = '198.51.100.1') {
  const result = await request(env, '/v1/vaults', { method: 'POST', body: { consent: true }, headers: { 'CF-Connecting-IP': ip } });
  assert.equal(result.status, 201);
  return result.json();
}
function imageData(bytes = PNG) { return 'data:image/png;base64,' + Buffer.from(bytes).toString('base64'); }

test('capabilities are honest, browser origins are explicit, and private responses are not cached', async () => {
  const env = environment();
  const response = await request(env, '/v1/capabilities', { headers: { Origin: 'https://vyas-devgna.github.io' } });
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('Cache-Control'), 'no-store');
  assert.equal(response.headers.get('Access-Control-Allow-Origin'), 'https://vyas-devgna.github.io');
  assert.equal(response.headers.get('Access-Control-Allow-Credentials'), null);
  const caps = await response.json();
  assert.equal(caps.metadataSync, true); assert.equal(caps.metadataSearch, true);
  assert.equal(caps.originalBackup, false); assert.equal(caps.imageAnalysis, false);
  assert.equal(caps.identityRecognition, false); assert.equal(caps.semanticSearch, false);
  const blocked = await request(env, '/v1/health', { headers: { Origin: 'https://attacker.example' } });
  assert.equal(blocked.status, 403); assert.equal(blocked.headers.get('Access-Control-Allow-Origin'), null);
  assert.equal((await request(env, '/v1/library', { method: 'OPTIONS', headers: { Origin: 'http://localhost:5173' } })).status, 204);
  assert.equal((await request(env, '/v1/health', { headers: { Origin: 'http://localhost:9999' } })).status, 403);
});

test('vault keys are hashed at rest; malformed, wrong, and missing keys fail authentication', async () => {
  const env = environment(); const first = await vault(env);
  const row = env.DB.sql.prepare('SELECT * FROM vaults').get();
  assert.equal(row.key_hash, await sha256(first.recoveryKey));
  assert.notEqual(row.key_hash, first.recoveryKey);
  assert.equal((await request(env, '/v1/library')).status, 401);
  assert.equal((await request(env, '/v1/library', { key: 'invalid' })).status, 401);
  const bad = first.recoveryKey.slice(0, -1) + (first.recoveryKey.endsWith('a') ? 'b' : 'a');
  assert.equal((await request(env, '/v1/library', { key: bad })).status, 401);
  assert.equal((await request(env, '/v1/library', { key: first.recoveryKey })).status, 200);
  const buckets = env.DB.sql.prepare('SELECT bucket FROM rate_buckets').all();
  assert.ok(buckets.every(row => !row.bucket.includes('198.51.100.1')));
});

test('vault creation requires explicit consent, bounds IP/global creation, and accepts no oversized body', async () => {
  const env = environment();
  assert.equal((await request(env, '/v1/vaults', { method: 'POST', body: null })).status, 400);
  assert.equal((await request(env, '/v1/vaults', { method: 'POST', body: {} })).status, 400);
  assert.equal((await request(env, '/v1/vaults', { method: 'POST', body: { consent: true, padding: 'a'.repeat(2000) } })).status, 413);
  await vault(env); await vault(env); await vault(env);
  assert.equal((await request(env, '/v1/vaults', { method: 'POST', body: { consent: true } })).status, 429);
  const global = environment();
  for (let i = 0; i < LIMITS.vaultsGlobalPerDay; i++) await vault(global, '198.51.100.' + (i + 1));
  const exceeded = await request(global, '/v1/vaults', { method: 'POST', body: { consent: true }, headers: { 'CF-Connecting-IP': '203.0.113.1' } });
  assert.equal(exceeded.status, 429); assert.ok(exceeded.headers.has('Retry-After'));
});

test('atomic revisions preserve metadata and the FTS index across conflicts; search never crosses vaults', async () => {
  const env = environment(); const a = await vault(env); const b = await vault(env);
  const snapshot = {
    photos: [{ id: 'photo-a', caption: 'Sunshine on a window', fileName: 'orange-cat.png', tags: ['loaf'], suggestedTags: ['secret-unconfirmed'], catIds: ['cat-a'] }],
    cats: [{ id: 'cat-a', name: 'Mochi', aliases: ['Momo'] }], collections: [],
  };
  const saved = await request(env, '/v1/library', { key: a.recoveryKey, method: 'PUT', body: { revision: 0, snapshot } });
  assert.equal(saved.status, 200); assert.equal((await saved.json()).revision, 1);
  const query = await request(env, '/v1/search?q=mochi%20loaf', { key: a.recoveryKey });
  assert.deepEqual((await query.json()).items.map(item => item.photoId), ['photo-a']);
  const unconfirmed = await request(env, '/v1/search?q=secret-unconfirmed', { key: a.recoveryKey });
  assert.equal((await unconfirmed.json()).items.length, 0);
  const isolated = await request(env, '/v1/search?q=mochi', { key: b.recoveryKey });
  assert.equal((await isolated.json()).items.length, 0);
  const privateSnapshot = await request(env, '/v1/library', { key: b.recoveryKey });
  assert.deepEqual((await privateSnapshot.json()).snapshot, empty());
  const conflict = await request(env, '/v1/library', { key: a.recoveryKey, method: 'PUT', body: { revision: 0, snapshot: empty() } });
  assert.equal(conflict.status, 409);
  const retained = await request(env, '/v1/search?q=moch', { key: a.recoveryKey });
  assert.equal((await retained.json()).items.length, 1);
  assert.equal((await request(env, '/v1/search?q=%22%20OR%20*', { key: a.recoveryKey })).status, 200);
});

test('snapshot validation prevents binary data, credentials, excess records, and malformed revisions', async () => {
  for (const field of [{ preview: 'anything' }, { original: {} }, { recoveryKey: 'secret' }, { caption: 'data:image/png;base64,abc' }]) {
    assert.throws(() => validateSnapshot({ ...empty(), photos: [{ id: 'a', ...field }] }), error => error.code === 'metadata_only');
  }
  assert.throws(() => validateSnapshot({ ...empty(), photos: Array.from({ length: 2001 }, () => ({})) }), error => error.status === 413);
  const env = environment(); const a = await vault(env);
  assert.equal((await request(env, '/v1/library', { method: 'PUT', key: a.recoveryKey, body: null })).status, 400);
  assert.equal((await request(env, '/v1/library', { method: 'PUT', key: a.recoveryKey, body: { revision: 0, snapshot: { ...empty(), photos: [null] } } })).status, 400);
});

test('request byte limits apply to streamed bytes even when Content-Length is absent or false', async () => {
  const make = () => new Request('https://example.test', { method: 'POST', body: new ReadableStream({ start(controller) { controller.enqueue(new Uint8Array(11)); controller.close(); } }), duplex: 'half' });
  await assert.rejects(() => readBounded(make(), 10), error => error.status === 413);
  assert.equal((await readBounded(make(), 11)).length, 11);
});

test('model output is constrained, normalized, and never creates a cat identity', () => {
  const parsed = parseSuggestion({ response: JSON.stringify({ caption: 'A cat\u0000 in a box.', tags: ['BOX', 'box', 'Mochi', 'calico'], catCount: 1, catId: 'made-up' }) });
  assert.deepEqual(parsed, { caption: 'A cat  in a box.', tags: ['box', 'calico'], catCount: 1 });
  assert.throws(() => parseSuggestion({ response: 'not JSON' }), error => error.status === 502);
  assert.equal(parseSuggestion({ caption: '', tags: [], catCount: 100 }).catCount, null);
  assert.deepEqual(parseSuggestion({ response: { caption: 'A tabby.', tags: ['tabby'], catCount: 1 }, choices: [] }), { caption: 'A tabby.', tags: ['tabby'], catCount: 1 });
});

test('analysis needs consent, caches by vault and image, and leaves confirmed tags untouched', async () => {
  let calls = 0;
  const env = environment({ AI_ENABLED: 'true', AI: { async run() { calls++; return { response: '{"caption":"A tabby in a box.","tags":["box","tabby"],"catCount":1}' }; } } });
  const a = await vault(env); const b = await vault(env);
  const input = { consent: true, imageDataUrl: imageData() };
  assert.equal((await request(env, '/v1/analyze', { method: 'POST', key: a.recoveryKey, body: { ...input, consent: false } })).status, 400);
  assert.equal(calls, 0);
  const first = await request(env, '/v1/analyze', { method: 'POST', key: a.recoveryKey, body: input });
  assert.equal(first.status, 200); assert.equal((await first.json()).identity, 'unknown');
  const cached = await request(env, '/v1/analyze', { method: 'POST', key: a.recoveryKey, body: input });
  assert.equal((await cached.json()).cacheHit, true); assert.equal(calls, 1);
  assert.equal((await request(env, '/v1/analyze', { method: 'POST', key: b.recoveryKey, body: input })).status, 200);
  assert.equal(calls, 2);
  assert.equal(env.DB.sql.prepare('SELECT snapshot FROM vaults WHERE id = ?').get(a.vaultId).snapshot, JSON.stringify(empty()));
});

test('analysis lease prevents duplicate concurrent inference and provider failures are recoverable', async () => {
  let release; let entered;
  const started = new Promise(resolve => { entered = resolve; });
  const env = environment({ AI_ENABLED: 'true', AI: { async run() { entered(); await new Promise(resolve => { release = resolve; }); return { response: '{"caption":"A cat.","tags":[],"catCount":1}' }; } } });
  const a = await vault(env); const options = { method: 'POST', key: a.recoveryKey, body: { consent: true, imageDataUrl: imageData() } };
  const first = request(env, '/v1/analyze', options); await started;
  const duplicate = await request(env, '/v1/analyze', options);
  assert.equal(duplicate.status, 409); release(); assert.equal((await first).status, 200);
  env.AI.run = async () => { throw new Error('provider detail must not leak'); };
  const failed = await request(env, '/v1/analyze', { ...options, body: { consent: true, imageDataUrl: imageData(Uint8Array.from([...PNG, 9])) } });
  assert.equal(failed.status, 503); assert.ok(!(await failed.text()).includes('provider detail'));
  assert.equal(env.DB.sql.prepare("SELECT COUNT(*) AS n FROM analyses WHERE status = 'failed'").get().n, 1);
});

test('per-vault analysis daily ceiling prevents excess inference and malformed images fail early', async () => {
  let calls = 0;
  const env = environment({ AI_ENABLED: 'true', AI: { async run() { calls++; return { response: '{"caption":"A cat.","tags":[],"catCount":1}' }; } } });
  const a = await vault(env);
  const options = { method: 'POST', key: a.recoveryKey };
  assert.equal((await request(env, '/v1/analyze', { ...options, body: { consent: true, imageDataUrl: 'https://example.test/photo.png' } })).status, 400);
  assert.equal((await request(env, '/v1/analyze', { ...options, body: { consent: true, imageDataUrl: imageData(new Uint8Array(12)) } })).status, 400);
  for (let i = 0; i < LIMITS.analysesPerVaultPerDay; i++) {
    const result = await request(env, '/v1/analyze', { ...options, body: { consent: true, imageDataUrl: imageData(Uint8Array.from([...PNG, i])) } });
    assert.equal(result.status, 200);
  }
  assert.equal((await request(env, '/v1/analyze', { ...options, body: { consent: true, imageDataUrl: imageData(Uint8Array.from([...PNG, 99])) } })).status, 429);
  assert.equal(calls, LIMITS.analysesPerVaultPerDay);
});

test('unavailable storage never reports backup, and checksum verification precedes private R2 storage', async () => {
  const env = environment(); const a = await vault(env); const hash = await sha256(PNG);
  const options = { method: 'PUT', key: a.recoveryKey, raw: PNG, headers: { 'Content-Type': 'image/png', 'X-File-Name': 'photo.png' } };
  const unavailable = await request(env, '/v1/media/' + hash, options);
  assert.equal(unavailable.status, 503); assert.equal((await unavailable.json()).error.code, 'backup_unavailable');
  env.ORIGINALS = new R2();
  assert.equal((await request(env, '/v1/media/' + '0'.repeat(64), options)).status, 422);
  assert.equal(env.ORIGINALS.objects.size, 0);
  const saved = await request(env, '/v1/media/' + hash, options);
  assert.equal(saved.status, 201); assert.equal((await saved.json()).status, 'backed_up');
  const duplicate = await request(env, '/v1/media/' + hash, options);
  assert.equal((await duplicate.json()).duplicate, true); assert.equal(env.ORIGINALS.objects.size, 1);
  const original = await request(env, '/v1/media/' + hash, { key: a.recoveryKey });
  assert.equal(original.status, 200); assert.deepEqual(new Uint8Array(await original.arrayBuffer()), PNG);
  assert.equal(original.headers.get('X-Content-Sha256'), hash);
  const b = await vault(env);
  assert.equal((await request(env, '/v1/media/' + hash, { key: b.recoveryKey })).status, 404);
  const list = await request(env, '/v1/media', { key: b.recoveryKey });
  assert.equal((await list.json()).items.length, 0);
  await request(env, '/v1/media/' + hash, { key: b.recoveryKey, method: 'DELETE' });
  assert.equal(env.ORIGINALS.objects.size, 1);
  assert.equal((await request(env, '/v1/media/' + hash, { key: a.recoveryKey, method: 'DELETE' })).status, 200);
  assert.equal(env.ORIGINALS.objects.size, 0);
});

test('file and vault quotas apply before storage; missing duplicate objects never report backup', async () => {
  const env = environment({ ORIGINALS: new R2() }); const a = await vault(env); const hash = await sha256(PNG);
  assert.equal((await request(env, '/v1/media/' + hash, { key: a.recoveryKey, method: 'PUT', raw: PNG, headers: { 'Content-Type': 'image/png', 'Content-Length': String(LIMITS.originalBytes + 1) } })).status, 413);
  const insert = env.DB.sql.prepare("INSERT INTO media (vault_id, hash, object_key, mime, size, filename, status, operation, updated_at) VALUES (?, ?, ?, 'image/png', 1, 'x', 'ready', 'fixture', ?)");
  for (let i = 0; i < 200; i++) insert.run(a.vaultId, String(i).padStart(64, '0'), 'fixture/' + i, new Date().toISOString());
  assert.equal((await request(env, '/v1/media/' + hash, { key: a.recoveryKey, method: 'PUT', raw: PNG, headers: { 'Content-Type': 'image/png' } })).status, 413);
  const duplicate = await request(env, '/v1/media/' + '0'.repeat(64), { key: a.recoveryKey, method: 'PUT', raw: PNG, headers: { 'Content-Type': 'image/png' } });
  assert.equal(duplicate.status, 422);
  const lost = environment({ ORIGINALS: new R2() }); const owner = await vault(lost);
  const upload = { key: owner.recoveryKey, method: 'PUT', raw: PNG, headers: { 'Content-Type': 'image/png' } };
  assert.equal((await request(lost, '/v1/media/' + hash, upload)).status, 201);
  lost.ORIGINALS.objects.clear();
  const missing = await request(lost, '/v1/media/' + hash, upload);
  assert.equal(missing.status, 409);
  assert.equal((await missing.json()).error.code, 'original_missing');
});

test('whole-vault deletion can resume after a storage outage and removes the private search index', async () => {
  const storage = new R2(); const env = environment({ ORIGINALS: storage }); const a = await vault(env);
  await request(env, '/v1/library', { key: a.recoveryKey, method: 'PUT', body: { revision: 0, snapshot: { ...empty(), photos: [{ id: 'a', caption: 'Sunshine', tags: [] }] } } });
  const hash = await sha256(PNG);
  await request(env, '/v1/media/' + hash, { key: a.recoveryKey, method: 'PUT', raw: PNG, headers: { 'Content-Type': 'image/png' } });
  const originalDelete = storage.delete.bind(storage);
  storage.delete = async () => { throw new Error('temporary outage'); };
  assert.equal((await request(env, '/v1/vault', { key: a.recoveryKey, method: 'DELETE' })).status, 500);
  assert.equal((await request(env, '/v1/library', { key: a.recoveryKey })).status, 410);
  storage.delete = originalDelete;
  assert.equal((await request(env, '/v1/vault', { key: a.recoveryKey, method: 'DELETE' })).status, 200);
  assert.equal(storage.objects.size, 0);
  assert.equal(env.DB.sql.prepare('SELECT COUNT(*) AS n FROM photo_search').get().n, 0);
  assert.equal(env.DB.sql.prepare('SELECT COUNT(*) AS n FROM vaults').get().n, 0);
  assert.equal((await request(env, '/v1/library', { key: a.recoveryKey })).status, 401);
});

test('metadata supports bounded local videos and poster analysis without promising original video backup', async () => {
  const env = environment(); const a = await vault(env);
  const snapshot = { ...empty(), photos: [{
    id: 'video-a', fileName: 'Mochi playing.mp4', mimeType: 'video/mp4', mediaType: 'video',
    byteSize: 100 * 1024 * 1024, duration: 12.5, caption: 'Mochi playing', tags: ['playing'],
  }] };
  const saved = await request(env, '/v1/library', { key: a.recoveryKey, method: 'PUT', body: { revision: 0, snapshot } });
  assert.equal(saved.status, 200);
  const restored = await (await request(env, '/v1/library', { key: a.recoveryKey })).json();
  assert.equal(restored.snapshot.photos[0].mediaType, 'video');
  assert.equal(restored.snapshot.photos[0].duration, 12.5);
  const caps = await (await request(env, '/v1/capabilities')).json();
  assert.equal(caps.originalBackup, false); assert.equal(caps.videoOriginalBackup, false);
  assert.equal(caps.analysisScope, 'single-image-or-video-poster');
  assert.equal(caps.limits.originalBytes, 10 * 1024 * 1024);
  for (const changed of [
    { duration: 0 }, { duration: -1 }, { duration: '12' }, { duration: null },
    { byteSize: 100 * 1024 * 1024 + 1 }, { mimeType: 'video/avi' }, { mediaType: 'image' },
  ]) {
    assert.throws(() => validateSnapshot({ ...snapshot, photos: [{ ...snapshot.photos[0], ...changed }] }), error => error.code === 'invalid_media');
  }
  assert.doesNotThrow(() => validateSnapshot({ ...snapshot, photos: [{ ...snapshot.photos[0], duration: undefined, mimeType: 'video/webm' }] }));
  assert.doesNotThrow(() => validateSnapshot({ ...snapshot, photos: [{ ...snapshot.photos[0], mimeType: 'video/quicktime' }] }));
  assert.throws(() => validateSnapshot({ ...snapshot, photos: [{ id: 'photo', mimeType: 'image/jpeg', byteSize: 20 * 1024 * 1024 + 1 }] }), error => error.code === 'invalid_media');
});


