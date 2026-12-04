// Read-only CDN smoke: no vault creation, uploads, or cloud inference.
import assert from 'node:assert/strict';
const base = process.env.MEWSEUM_CDN_URL || 'https://mewseum-api.vyasdevgna.workers.dev';
const capabilities = await (await fetch(base + '/v1/capabilities')).json();
assert.equal(capabilities.cloudInference, false);
assert.equal(capabilities.userDataStorage, false);
assert.equal(capabilities.publicModelAssets, true);
const retired = await fetch(base + '/v1/analyze', { method: 'POST' });
assert.equal(retired.status, 410);
const model = capabilities.model;
const config = await fetch(base + '/models/' + model.id + '/resolve/' + model.revision + '/config.json');
assert.equal(config.status, 200);
assert.equal((await config.json()).model_type, 'clip');
console.log('Public model CDN works; cloud analysis and user-data storage are disabled.');

