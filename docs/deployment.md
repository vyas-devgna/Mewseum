# Deployment and PWA behavior

## GitHub Pages

- Repository: `vyas-devgna/Mewseum`
- Published URL: https://vyas-devgna.github.io/Mewseum/
- Workflow: `.github/workflows/pages.yml`
- Branch: `main`

Pages is configured for GitHub Actions and has deployed successfully. Pushes and manual runs on `main` validate the source, build `dist`, upload the artifact, and publish to the `github-pages` environment. Pull requests validate without publishing. Consult the workflow run for the commit you are reviewing; a successful earlier run does not establish that a later push is already live.

The build job uses read-only repository access. The deploy job alone receives `pages: write` and `id-token: write`; checkout does not persist credentials. Official Actions are pinned to immutable commits in the workflow. Node.js 24 and `npm ci --ignore-scripts` reproduce the locked dependency installation without an unused native Node ONNX download.

If copying this project to another repository, enable **Settings → Pages → Source: GitHub Actions**. The default workflow token does not enable Pages administration. Do not add deployment credentials to source or frontend variables.

## Build path and app identity

Production defaults to `/Mewseum/`, including its capital M. Development defaults to `/`. The manifest id, start URL, scope, icons, and service-worker registration follow the configured base. Override `VITE_BASE_PATH` only when intentionally changing the hosting path; changing app identity/scope affects installations. Components use `import.meta.env.BASE_URL` for artwork.

`VITE_API_URL` remains a historical public configuration variable for archived cloud-client code; the current local AI module uses pinned public asset origins in `src/local-ai.shared.ts`. Do not place secrets in any `VITE_` variable.

## Service worker and storage

`vite-plugin-pwa` generates a Workbox service worker. It precaches app scripts, styles, fonts, icons, and shipped artwork. It does not cache private API responses or user videos in the app-shell cache. Imported originals and previews live in IndexedDB. The optional local model/runtime has a separate versioned public Cache Storage cache managed by local AI code.

Updates use prompt mode, allowing an explicit reload after edits/imports finish. Build-cache cleanup does not delete the application database. The service worker is disabled in the dev server; install/offline acceptance checks must use a production build over HTTPS or localhost. A manifest and successful build alone are not proof that every browser can install the app.

`usePwa` in `src/pwa.ts` is mounted once. It exposes install availability, standalone status, explicit update handling, offline-ready state, and registration errors. Browser camera inputs and outbound Web Share are feature detected. **Inbound Android Web Share Target, native background indexing, MediaSession integration, and native Android widgets are not implemented in this PWA checkpoint.** The Android handoff includes native sharing and lifecycle work.

Fresh storage opens onboarding with zero saved media/profiles. Existing libraries bypass onboarding to preserve user work. The optional cat-name step creates only the user’s chosen profile; no demonstration photos are seeded. AI is off by default.

## Cloudflare public CDN

Origin: https://mewseum-api.vyasdevgna.workers.dev

Current entry point: `worker/src/index.mjs`. The deployment has no AI, D1, or R2 binding and no scheduled job. Only fixed public model/runtime GET/HEAD downloads and health/capability responses are active. Retired private endpoints return HTTP 410 without reading bodies. Historical vault code is archived and must not be reconnected.

The Pages workflow needs no Cloudflare token. `worker/deploy.mjs` deploys the CDN separately using a securely provided `CLOUDFLARE_API_TOKEN`. See [cloud-api.md](cloud-api.md) for exact allowed routes, live verification, and historical resources retained without active bindings.

## Local AI boundary

TinyCLIP and its runtime are opt-in and total 54,840,463 decoded artifact bytes, approximately 55 MB, plus app files. Image/text inference executes in a dedicated browser worker; video indexing uses a single poster. Confirmed tags, captions, and cat identities remain under user control. The queue runs while the app can execute and may be suspended by the browser; it is not an OS background service.

The production build, numerical tests, and public file integrity checks pass. Browser inference, offline inference, thermal/memory behavior, and Android acceleration require the checks in [local-ai.md](local-ai.md). The build currently emits a large runtime WASM artifact outside the shell precache; verify actual download/cache behavior on the target browser before making bandwidth or offline-performance claims.

## Media and migration

See [MEDIA.md](../src/lib/MEDIA.md) for import validation, duplicate behavior, supported formats, video posters, and storage semantics. ZIP v1 supports full and selected exports with original bytes and relationships. Prefs, embeddings, model files, and queue state are excluded. Restore is additive, checksum validated, and atomic, but decoding and memory limits are browser dependent.

For native Android, implement the ZIP import bridge before asking users to migrate. Keep originals byte-identical, validate checksums, preserve manual metadata, and regenerate local indexes. Follow [ANDROID_NATIVE_HANDOFF.md](ANDROID_NATIVE_HANDOFF.md).

## Release acceptance still needed

- Fresh install, skipped/completed onboarding, zero-content state, and persistent user-created data on physical Android.
- Actual image/video import, playback, sharing, original export, ZIP restore, and codec compatibility.
- Installability, app updates, cold offline launch, storage pressure, and interrupted imports.
- Real local AI image/text inference, public-only network traffic, cached offline inference, interrupted download recovery, and low-memory device performance.
- Keyboard/TalkBack, reduced motion, small screens, large font sizes, and navigation/lifecycle behavior.

These are explicit continuation tasks, not claims of completed device validation.

## Official deployment references

- https://docs.github.com/en/pages/getting-started-with-github-pages/using-custom-workflows-with-github-pages
- https://github.com/actions/configure-pages/blob/v6.0.0/action.yml
- https://vite-pwa-org.netlify.app/frameworks/react
- https://vite-pwa-org.netlify.app/guide/service-worker-strategies-and-behaviors
