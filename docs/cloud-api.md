# Cloudflare public model CDN

The current Mewseum application performs intelligence on the user's device. Cloudflare serves **only fixed public model/runtime files**, plus health and capability responses. It does not run inference or store application data.

See [local-ai.md](./local-ai.md) for the exact model revision, download budget, browser hook, verification limits, and native Android continuation notes.

## Deployed service

- Origin: `https://mewseum-api.vyasdevgna.workers.dev`
- Worker: `mewseum-api`
- Cloudflare account: `5e10e941c40c5e6e8d9f3805660cbe15`
- Current entry point: `worker/src/index.mjs`
- Deployment configuration: `worker/deploy-metadata.json`
- Active AI, D1, and R2 bindings: **none**
- Cron triggers: **none**
- Request observability: disabled
- Public assets: immutable TinyCLIP repository revision and immutable ONNX Runtime package version, with explicit file allowlists.

A historical D1 database remains undeleted (`mewseum`, id `554b6a3c-fddb-4342-877b-764499c2032e`). It is not bound to the current Worker. An unused historical `RATE_LIMIT_SALT` secret remains because automatic approval review declined its unnecessary deletion. The current source never accesses it.

No R2 bucket was created or billing enabled.

## Routes

| Request | Behavior |
| --- | --- |
| GET `/v1/health` or `/health` | Public service health |
| GET `/v1/capabilities` or `/capabilities` | Cloud inference, metadata sync/search, and media backup are all false |
| GET/HEAD pinned `/models/...` | Enumerated immutable model/config/tokenizer files |
| GET/HEAD pinned `/runtime/...` | Enumerated immutable ONNX Runtime WASM/loader files |
| Retired `/v1/analyze`, vault, library, and photo routes | HTTP 410; bodies are not read and no service binding is accessed |
| Arbitrary upstream URL, revision, repository, file, or query parameter | Rejected |
| Credentials on public file requests | Rejected |

Public GET/HEAD responses allow credential-free CORS and use `Cache-Control: public, max-age=31536000, immutable`. The proxy never forwards client cookies, Authorization, other request headers, request bodies, or query strings upstream. Only successful public file responses are edge-cached.

## Verification

The CDN unit tests assert that retired APIs do not read request bodies or use service bindings; public proxy requests use only a fixed upstream URL; credentials and arbitrary assets are rejected. Live checks confirmed:

- Capabilities respond HTTP 200 with `cloudInference: false`, `userDataStorage: false`, and `publicModelAssets: true`.
- `POST /v1/analyze` responds HTTP 410.
- A pinned model configuration GET succeeds and identifies the CLIP model architecture.
- Pinned model weights and runtime WASM HEAD requests succeed with immutable public caching and public CORS.
- Full pinned runtime loader and WASM downloads succeed and their byte lengths/SHA-256 hashes match the installed official package (recorded in `local-ai.md`).
- A full model weights GET succeeds: 24,281,512 bytes, SHA-256 matches the pinned model manifest.
- Weights advertise 24,281,512 bytes. Runtime compression may omit Content-Length in the external HEAD response; the browser checks downloaded asset lengths against the pinned manifest.

These checks do not establish successful browser inference or Android performance. Follow the acceptance list in [local-ai.md](./local-ai.md).

## Deployment

```sh
node --test worker/test/cdn.test.mjs
# Supply CLOUDFLARE_API_TOKEN through the deployment secret mechanism.
node worker/deploy.mjs
node worker/smoke-live.mjs
```

The REST deployment helper uploads only the public CDN module, requests no application-data bindings, enables its existing workers.dev hostname, and removes the obsolete cron schedule. It cannot initialize databases or re-enable cloud inference.

## Historical code

`worker/archive/legacy-vault.mjs` and the initial D1 migration preserve the earlier implementation for reference. Regression tests for that historical code import the archive explicitly. **It is not the deployed Worker.** The old `src/cloud.ts` and `src/automation.ts` are no longer imported by the current app and must not be reconnected during native migration.

The earlier vault recovery, cloud analysis, cloud metadata synchronization, and original-backup API descriptions are retired. Do not advertise or invoke them.

