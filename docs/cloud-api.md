# Mewseum cloud API

## Deployed service

Base URL: **https://mewseum-api.vyasdevgna.workers.dev**

This API is the optional cloud companion to the installable, device-first PWA. Importing, organizing, searching, favoriting, exporting, and restoring pictures work locally. Cloud functions are explicit user actions.

The deployed preview supports private metadata sync, indexed search over confirmed metadata, and real opt-in image suggestions through Cloudflare Workers AI. **Original-file cloud backup is not enabled.** Cloudflare's R2 API currently returns HTTP 403 / code 10042, requiring account activation through its dashboard. No storage billing was activated and no R2 bucket was created.

Live validation covered vault creation, metadata transactions, FTS search, tenant isolation, revision conflicts, real inference, cached repeat inference, and deletion of the temporary vaults.

| Resource | Configuration |
| --- | --- |
| Worker | mewseum-api |
| Workers hostname | mewseum-api.vyasdevgna.workers.dev |
| Cloudflare account | 5e10e941c40c5e6e8d9f3805660cbe15 |
| D1 database | mewseum |
| D1 database ID | 554b6a3c-fddb-4342-877b-764499c2032e |
| Database binding | DB |
| Model binding | AI |
| Vision model | @cf/meta/llama-4-scout-17b-16e-instruct |
| R2 binding | ORIGINALS — not currently configured |
| Secret binding | RATE_LIMIT_SALT — generated remotely; never committed |
| Scheduled cleanup | 17 3 * * * UTC, expired rate counters only |

Account and database identifiers are configuration, not credentials. API tokens and the server salt must remain secret.

## Capability contract

Read GET /v1/capabilities before presenting cloud functionality. A successful response currently includes:

~~~json
{
  "metadataSync": true,
  "metadataSearch": true,
  "originalBackup": false,
  "imageAnalysis": true,
  "identityRecognition": false,
  "semanticSearch": false,
  "analysisModel": "@cf/meta/llama-4-scout-17b-16e-instruct",
  "storageMode": "private-cloud-metadata-local-originals"
}
~~~

The response also contains version and limits. Availability can change if bindings or the provider allowance change. Model failures return an error; they never manufacture suggestions.

Display metadata-sync success as **metadata synced**, not as pictures backed up. The metadata endpoint deliberately returns originalsBackedUp: false. Only a verified original-upload response may change a picture to a backed-up state.

## Authentication and recovery

POST /v1/vaults with {"consent":true} creates a private anonymous vault and returns:

~~~json
{
  "vaultId": "a-new-uuid",
  "recoveryKey": "returned-once-private-bearer-key",
  "revision": 0,
  "capabilities": {}
}
~~~

The real key contains a random vault ID and 256 random bits. Only its SHA-256 hash is stored in D1. Every private request supplies:

~~~text
Authorization: Bearer <recoveryKey>
~~~

Keys never belong in URLs, analytics, metadata snapshots, public repositories, or logs. The client stores its connection in IndexedDB, scoped to the API address. It exposes the key to the user through an explicit recovery-key action.

The key grants full access to that vault. There is no password, email account, key lookup, or administrator recovery endpoint. Losing it means losing access to the cloud metadata. Losing browser storage can also lose local originals; the downloadable archive remains essential while R2 is unavailable.

GET /v1/vault validates an existing key and returns its ID, creation time, revision, and capabilities. Recovering a connection does not download or replace device pictures. The client exposes getCloudMetadata() for explicit review/export; it never silently applies a remote snapshot.

## Endpoint reference

All successful JSON and binary responses use Cache-Control: no-store. Errors have the shape {"error":{"code":"…","message":"…"}}.

| Method and route | Authentication | Purpose |
| --- | --- | --- |
| GET /v1/health | None | Service name, status, and version |
| GET /v1/capabilities | None | Current supported operations and limits |
| POST /v1/vaults | None | Create a consented, rate-limited vault |
| GET /v1/vault | Bearer key | Validate connection and read revision |
| DELETE /v1/vault | Bearer key | Remove cloud data; retain local collection |
| GET /v1/library | Bearer key | Read revision and metadata snapshot |
| PUT /v1/library | Bearer key | Save metadata with optimistic concurrency |
| GET /v1/search?q=… | Bearer key | Search this vault's confirmed metadata |
| POST /v1/analyze | Bearer key | Analyze a consented image preview |
| GET /v1/media | Bearer key | List verified originals, if any |
| PUT /v1/media/:sha256 | Bearer key | Upload and verify an original when R2 is enabled |
| GET /v1/media/:sha256 | Bearer key | Download an original owned by this vault |
| DELETE /v1/media/:sha256 | Bearer key | Remove an original owned by this vault |

### Metadata sync and conflicts

GET /v1/library returns revision, snapshot, and updatedAt. To save, send PUT /v1/library:

~~~json
{
  "revision": 1,
  "snapshot": {
    "photos": [
      {
        "id": "photo-id",
        "caption": "Mochi in the sunny window",
        "fileName": "mochi.png",
        "tags": ["loaf", "window"],
        "catIds": ["cat-id"],
        "suggestedTags": [],
        "rejectedTags": []
      }
    ],
    "cats": [
      {
        "id": "cat-id",
        "name": "Mochi",
        "aliases": []
      }
    ],
    "collections": []
  }
}
~~~

Photo records need unique IDs. Omit original, preview, browser blob: URLs, data: URLs, and credentials. The frontend strips original/preview blobs before serialization. Confirmed and rejected suggestions can remain in metadata so corrections survive sync.

On success, the server returns the next revision. A stale revision returns HTTP 409 / revision_conflict. The client does not fetch a newer revision and retry automatically. The owner must review which collection should be saved. A D1 batch transaction updates the snapshot and search index together; a per-write nonce prevents a stale writer from replacing the index.

### Confirmed metadata search

GET /v1/search?q=mochi%20loaf returns:

~~~json
{
  "items": [
    { "photoId": "photo-id", "score": -2.1 }
  ],
  "source": "confirmed-metadata"
}
~~~

SQLite FTS5 indexes captions, filenames, confirmed tags, explicitly assigned cat names/aliases, and optional OCR text. Pending suggestions and rejected tags are excluded from this index. A lower FTS score ranks earlier; it is not a confidence or identity score.

Queries accept 1–256 characters. Up to eight literal word prefixes are joined with AND, and up to 60 results are returned. Search operators are not interpolated into SQL. Results always include a vault ownership filter. This is indexed text search; no embeddings or visual semantic-search service are claimed.

### Opt-in image analysis

POST /v1/analyze accepts:

~~~json
{
  "consent": true,
  "imageDataUrl": "data:image/jpeg;base64,..."
}
~~~

JPEG, PNG, and WebP previews are accepted; remote image URLs are rejected. The client generates a JPEG at a maximum side of 1,024 pixels and reduces its size until it is at most 512 KiB. Canvas encoding strips original file metadata. The original is never sent by this operation.

A successful response looks like:

~~~json
{
  "suggestion": {
    "caption": "A tabby cat sitting by a window.",
    "tags": ["tabby", "window", "indoors"],
    "catCount": 1
  },
  "model": "@cf/meta/llama-4-scout-17b-16e-instruct",
  "cacheHit": false,
  "identity": "unknown"
}
~~~

The model receives a constrained descriptive prompt and JSON schema. The parser supports text JSON and the parsed-object format actually returned by Workers AI guided JSON. Tags are normalized against an allowlist. Malformed output fails without modifying the photo.

The API does not identify individual cats or assign profiles. Suggestions can be wrong; user-confirmed labels remain authoritative. Rejecting a suggestion is a metadata action. The model is instructed not to infer health, personality, emotions, location, or capture dates and to treat text inside images as content rather than instructions.

Results are cached per vault, image hash, and model. A database lease avoids simultaneous duplicate inference. Cached results do not consume another inference allowance. Failed calls can be retried subject to daily limits. Preview bytes are not stored in D1 or R2 by this Worker; Cloudflare Workers AI still processes them. Do not describe this as on-device AI, end-to-end encryption, or guaranteed zero-retention provider processing.

### Original backup when R2 is enabled

The implementation is tested with an R2 double, but the deployed account has no ORIGINALS binding. Uploads currently return HTTP 503 / backup_unavailable.

With an activated private bucket bound as ORIGINALS, the upload route takes raw JPEG, PNG, WebP, or GIF bytes. Set the correct Content-Type; optional X-File-Name is sanitized for downloads. The path hash must be the lowercase SHA-256 of those exact bytes.

The Worker bounds the stream, checks image signature and MIME type, calculates SHA-256, reserves quota in D1, writes to R2 with a checksum, verifies stored size, then commits status: backed_up. Object keys contain a unique operation ID so deletion and retries cannot remove a newer version accidentally. Duplicate responses also verify the object still exists.

All media queries are scoped to the authenticated vault. There is no public bucket URL or unauthenticated photo endpoint. Downloads use attachment disposition and nosniff.

Deletion is retryable. A whole-vault deletion interrupted by storage failure can resume using the same key. Success is returned only after object and metadata removal. Rate-limit counters expire separately for abuse control.

## Preview limits

Daily windows are UTC days. Constants live in worker/src/index.mjs.

| Operation | Limit |
| --- | --- |
| Cloud metadata snapshot | 512 KiB serialized |
| Photo metadata records | 2,000 per vault |
| Cat profiles / collections | 500 each per snapshot |
| Original image | 10 MiB each when R2 is enabled |
| Originals per vault | 200 files and 250 MiB total when R2 is enabled |
| AI preview | 512 KiB decoded |
| Inference requests | 20 per vault per day |
| Global inference requests | 100 per day |
| Vault creation by IP | 3 per day |
| Global vault creation | 20 per day |
| Total active/deleting vaults | 200 |
| Authenticated requests | 180 per vault per minute |

Creation uses a daily salted hash of Cloudflare's source-IP header. The raw IP is not stored. Personal limits are checked before global inference/creation counters, so repeated calls from an already-limited account do not exhaust other users' global allowance. Scheduled cleanup removes expired counters.

This is a bounded early preview. There is no billing portal, subscription enforcement, multi-user sharing, background upload queue, or account-level recovery flow.

## Browser contract

Allowed browser origin: https://vyas-devgna.github.io.

Development permits HTTP localhost and 127.0.0.1 on ports 5173, 4173, and 3000. The GitHub project path /Mewseum/ is not part of an origin. Other browser origins are rejected; non-browser clients still require a key for private endpoints. CORS does not replace authentication, and cookies are not used.

The frontend module src/cloud.ts accepts VITE_API_URL at build time and exports getCapabilities, getVault, createVault, recoverVault, syncMetadata, getCloudMetadata, analyzePhoto, and deleteVault. Importing the module performs no automatic sync or inference.

## Deployment

worker/deploy-metadata.json describes nonsecret bindings and observability. No Wrangler project is required: worker/deploy.mjs uses the documented Cloudflare REST upload API.

Supply a scoped token as the CLOUDFLARE_API_TOKEN environment secret and run:

~~~sh
node worker/deploy.mjs
~~~

The deployed database already has the initial migration. A fresh, dedicated database setup requires its correct IDs in configuration, then:

~~~sh
node worker/deploy.mjs --apply-schema --initialize-salt
~~~

Do not initialize the salt on routine deployments. The normal path preserves the secret binding. The helper enables the Workers hostname and daily counter cleanup. It never activates R2 or changes billing. Future schema changes need deliberate migrations.

A GitHub Actions API-deployment job needs a scoped Cloudflare token in repository secrets. The token is not embedded in the app, exposed by the connector, or committed. GitHub Pages deployment uses GitHub's normal Actions permissions independently.

## Verification

Run the backend tests on Node 24:

~~~sh
node --test worker/test/*.test.mjs
node --import tsx --test worker/test/cloud-client.test.ts
~~~

The 13 API tests use actual SQLite, FTS5, transactions, and constraints with R2 and AI doubles. The 3 client tests use IndexedDB emulation and controlled network responses. Coverage includes authentication, tenant isolation, CORS, bounded streams, consent, limits, revision conflicts, index consistency, model parsing, cache/lease behavior, checksums, quotas, deletion recovery, credential handling, and local-data preservation.

An explicit live test is available:

~~~sh
node worker/smoke-live.mjs
~~~

It creates two temporary vaults, exercises metadata and AI on generated sample artwork, then deletes the vaults. It consumes real preview allowance and should not run on every push. Original backup cannot be live-verified until R2 is activated and bound.

## Primary platform references

- [Cloudflare Workers module upload metadata](https://developers.cloudflare.com/workers/configuration/multipart-upload-metadata/)
- [D1 Worker binding and batch transactions](https://developers.cloudflare.com/d1/worker-api/d1-database/)
- [D1 SQLite SQL support](https://developers.cloudflare.com/d1/sql-api/sql-statements/)
- [Llama 4 Scout on Workers AI](https://developers.cloudflare.com/workers-ai/models/llama-4-scout-17b-16e-instruct/)
- [R2 Worker API](https://developers.cloudflare.com/r2/api/workers/workers-api-reference/)

