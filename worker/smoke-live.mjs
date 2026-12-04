import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const base = process.env.MEWSEUM_API_URL || 'https://mewseum-api.vyasdevgna.workers.dev';
const origin = 'https://vyas-devgna.github.io';
const keys = [];

async function api(path, { key, method = 'GET', body } = {}) {
  return fetch(base + path, {
    method,
    headers: { Origin: origin, ...(key ? { Authorization: 'Bearer ' + key } : {}), ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(90_000),
  });
}
async function create() {
  const response = await api('/v1/vaults', { method: 'POST', body: { consent: true } });
  assert.equal(response.status, 201, 'live vault creation');
  const created = await response.json();
  keys.push(created.recoveryKey);
  return created.recoveryKey;
}

try {
  const health = await api('/v1/health');
  assert.equal(health.status, 200);
  const capabilities = await (await api('/v1/capabilities')).json();
  console.log('Health:', health.status, 'metadata:', capabilities.metadataSync, 'backup:', capabilities.originalBackup, 'AI:', capabilities.imageAnalysis);
  const a = await create();
  const b = await create();
  const snapshot = { photos: [{ id: 'live-smoke-photo', caption: 'Mochi on the window', tags: ['loaf'], catIds: [] }], cats: [], collections: [] };
  const saved = await api('/v1/library', { key: a, method: 'PUT', body: { revision: 0, snapshot } });
  assert.equal(saved.status, 200, 'live metadata save');
  assert.equal((await saved.json()).revision, 1);
  const search = await (await api('/v1/search?q=mochi', { key: a })).json();
  assert.equal(search.items.length, 1, 'live indexed metadata search');
  const isolated = await (await api('/v1/search?q=mochi', { key: b })).json();
  assert.equal(isolated.items.length, 0, 'live tenant isolation');
  const conflict = await api('/v1/library', { key: a, method: 'PUT', body: { revision: 0, snapshot } });
  assert.equal(conflict.status, 409, 'live revision conflict');
  console.log('Private vault creation, metadata transaction, FTS search, isolation, and revision conflict: passed');
  if (capabilities.imageAnalysis) {
    const image = await readFile(new URL('../public/art/miso-1.webp', import.meta.url));
    assert.ok(image.length < capabilities.limits.analysisImageBytes);
    const body = { consent: true, imageDataUrl: 'data:image/webp;base64,' + image.toString('base64') };
    const response = await api('/v1/analyze', { key: a, method: 'POST', body });
    const result = await response.json();
    assert.equal(response.status, 200, 'live AI inference: ' + (result.error?.code || 'ok'));
    assert.equal(result.identity, 'unknown');
    assert.ok(Array.isArray(result.suggestion.tags));
    const cached = await (await api('/v1/analyze', { key: a, method: 'POST', body })).json();
    assert.equal(cached.cacheHit, true);
    console.log('Live Workers AI inference and cache: passed; model:', result.model, 'suggested tags:', result.suggestion.tags.join(', '));
  }
} finally {
  for (const key of keys) {
    const removed = await api('/v1/vault', { key, method: 'DELETE' });
    assert.equal(removed.status, 200, 'smoke vault cleanup');
  }
  if (keys.length) console.log('Temporary smoke vaults removed:', keys.length);
}

