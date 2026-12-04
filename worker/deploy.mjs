import { readFile } from 'node:fs/promises';
import { randomBytes } from 'node:crypto';

const accountId = process.env.CLOUDFLARE_ACCOUNT_ID || '5e10e941c40c5e6e8d9f3805660cbe15';
const token = process.env.CLOUDFLARE_API_TOKEN;
const scriptName = 'mewseum-api';
const databaseId = '554b6a3c-fddb-4342-877b-764499c2032e';
if (!token) throw new Error('Set CLOUDFLARE_API_TOKEN as a deployment secret. Never commit a token.');
const apiBase = 'https://api.cloudflare.com/client/v4/accounts/' + accountId;

async function api(path, method, body) {
  const isForm = body instanceof FormData;
  const response = await fetch(apiBase + path, {
    method,
    headers: { Authorization: 'Bearer ' + token, ...(isForm ? {} : { 'Content-Type': 'application/json' }) },
    body: isForm ? body : JSON.stringify(body),
    signal: AbortSignal.timeout(120_000),
  });
  const result = await response.json();
  if (!response.ok || !result.success) {
    // Do not print submitted metadata, environment values, headers, or secret bodies.
    const codes = result.errors?.map(error => error.code).join(', ') || 'unknown';
    throw new Error('Cloudflare ' + method + ' ' + path + ' failed (' + response.status + '; codes ' + codes + ').');
  }
  return result.result;
}

const metadata = JSON.parse(await readFile(new URL('./deploy-metadata.json', import.meta.url), 'utf8'));
const source = await readFile(new URL('./src/index.mjs', import.meta.url), 'utf8');
if (process.argv.includes('--initialize-salt')) {
  // First deployment only. Subsequent deployments preserve the secret binding.
  metadata.bindings.push({ type: 'secret_text', name: 'RATE_LIMIT_SALT', text: randomBytes(32).toString('hex') });
}
if (process.argv.includes('--apply-schema')) {
  const sql = await readFile(new URL('./migrations/0001_initial.sql', import.meta.url), 'utf8');
  await api('/d1/database/' + databaseId + '/query', 'POST', { sql });
  console.log('Initial D1 schema applied.');
}
const form = new FormData();
form.append('metadata', new Blob([JSON.stringify(metadata)], { type: 'application/json' }));
form.append('index.mjs', new Blob([source], { type: 'application/javascript+module' }), 'index.mjs');
await api('/workers/scripts/' + scriptName, 'PUT', form);
await api('/workers/scripts/' + scriptName + '/subdomain', 'POST', { enabled: true, previews_enabled: false });
await api('/workers/scripts/' + scriptName + '/schedules', 'PUT', [{ cron: '17 3 * * *' }]);
console.log('Mewseum API deployed: https://mewseum-api.vyasdevgna.workers.dev');

