import test from 'node:test';
import assert from 'node:assert/strict';
import worker, { MODEL_PREFIX, ASSETS } from '../src/index.mjs';

const request = (path, init = {}) => new Request('https://cdn.test' + path, init);
test('CDN has no cloud inference or user-data capability', async () => {
  const response = await worker.fetch(request('/v1/capabilities'), {}, {});
  const caps = await response.json();
  for (const key of ['imageAnalysis', 'metadataSync', 'metadataSearch', 'originalBackup', 'cloudInference', 'userDataStorage']) assert.equal(caps[key], false, key);
  assert.equal(caps.publicModelAssets, true);
});
test('all retired private routes return 410 without reading bodies or accessing bindings', async () => {
  const env = new Proxy({}, { get() { throw new Error('binding accessed'); } });
  for (const path of ['/v1/analyze', '/v1/vaults', '/v1/vault', '/v1/library', '/v1/photos/example/original']) {
    const req = request(path, { method: 'POST', body: 'private data must never be read' });
    const response = await worker.fetch(req, env, {});
    assert.equal(response.status, 410);
    assert.equal(req.bodyUsed, false);
  }
});
test('proxy permits only a pinned repository, revision, and enumerated file', async () => {
  for (const path of ['/https://attacker.test', '/models/other/resolve/main/model.onnx', MODEL_PREFIX + 'unknown.onnx', MODEL_PREFIX + 'tokenizer.json?url=https://attacker.test']) {
    const response = await worker.fetch(request(path), {}, {});
    assert.ok([400, 404].includes(response.status));
  }
  assert.equal((await worker.fetch(request(MODEL_PREFIX + 'config.json', { method: 'POST', body: 'no uploads' }), {}, {})).status, 405);
  assert.equal((await worker.fetch(request(MODEL_PREFIX + 'config.json', { headers: { Authorization: 'Bearer secret' } }), {}, {})).status, 400);
  const head = await worker.fetch(request(MODEL_PREFIX + 'onnx/model_quantized.onnx', { method: 'HEAD' }), {}, {});
  assert.equal(head.status, 200);
  assert.equal(head.headers.get('Content-Length'), String(ASSETS['onnx/model_quantized.onnx']));
  assert.equal(head.headers.get('Access-Control-Allow-Origin'), '*');
  assert.equal(head.headers.get('Access-Control-Allow-Credentials'), null);
});
test('asset fetching strips all client data and uses a fixed upstream URL', async () => {
  const previous = globalThis.fetch;
  let observed;
  globalThis.fetch = async (...args) => { observed = args; return new Response('public model config'); };
  try {
    const response = await worker.fetch(request(MODEL_PREFIX + 'config.json', { headers: { Cookie: 'private', 'X-Private': 'secret' } }), {}, {});
    assert.equal(response.status, 200);
    assert.match(observed[0], /^https:\/\/huggingface\.co\/onnx-community\/TinyCLIP-/);
    assert.equal(observed[1].method, 'GET');
    assert.deepEqual(observed[1].headers, { 'Accept-Encoding': 'identity' });
    assert.equal(observed[1].body, undefined);
    assert.equal(await response.text(), 'public model config');
    assert.match(response.headers.get('Cache-Control'), /immutable/);
  } finally { globalThis.fetch = previous; }
});

