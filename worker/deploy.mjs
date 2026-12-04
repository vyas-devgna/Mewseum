import { readFile } from 'node:fs/promises';

const accountId = process.env.CLOUDFLARE_ACCOUNT_ID || '5e10e941c40c5e6e8d9f3805660cbe15';
const token = process.env.CLOUDFLARE_API_TOKEN;
const scriptName = 'mewseum-api';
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
if (metadata.bindings.length) throw new Error('The public model CDN must not have AI, database, or storage bindings.');
const form = new FormData();
form.append('metadata', new Blob([JSON.stringify(metadata)], { type: 'application/json' }));
form.append('index.mjs', new Blob([source], { type: 'application/javascript+module' }), 'index.mjs');
await api('/workers/scripts/' + scriptName, 'PUT', form);
await api('/workers/scripts/' + scriptName + '/subdomain', 'POST', { enabled: true, previews_enabled: false });
await api('/workers/scripts/' + scriptName + '/schedules', 'PUT', []);
console.log('Mewseum public model CDN deployed: https://mewseum-api.vyasdevgna.workers.dev');

