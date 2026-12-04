# Deployment and PWA behavior

## GitHub Pages

The [Mewseum site](https://vyas-devgna.github.io/Mewseum/) presents Android distribution links and exports the old web library from the same origin. `.github/workflows/pages.yml` validates the web data code and publishes `npm run build:pages` from `main`. Pull requests validate without publishing. `.github/workflows/android.yml` builds Android and uploads development APKs separately.

The site uses the original IndexedDB database and ZIP v1 exporter. It reads the library when the user requests an export. The replacement `sw.js` unregisters the retired PWA worker during its next online update. It preserves browser storage and does not reload open tabs. Previously installed copies may continue to open cached content until they connect online and update.

To build the old web checkpoint locally, run `npm ci --ignore-scripts` under Node 24 and then `npm run build`. That command builds the React PWA for compatibility checks. `npm run build:pages` builds the Android site instead.

## Cloudflare public CDN

Origin: https://mewseum-api.vyasdevgna.workers.dev

Current entry point: `worker/src/index.mjs`. The deployment has no AI, D1, or R2 binding and no scheduled job. Only fixed public model/runtime GET/HEAD downloads and health/capability responses are active. Retired private endpoints return HTTP 410 without reading bodies. Historical vault code is archived and must not be reconnected.

The Pages workflow needs no Cloudflare token. `worker/deploy.mjs` deploys the CDN separately using a securely provided `CLOUDFLARE_API_TOKEN`. See [cloud-api.md](cloud-api.md) for exact allowed routes, live verification, and historical resources retained without active bindings.

## Android and older browser data

The [Android README](../android/README.md) documents local storage, settings, APKs, and the optional Android model. The [historical handoff](ANDROID_NATIVE_HANDOFF.md) and [media notes](../src/lib/MEDIA.md) document browser behavior and ZIP v1 limits.

## Official deployment references

- https://docs.github.com/en/pages/getting-started-with-github-pages/using-custom-workflows-with-github-pages
- https://github.com/actions/configure-pages/blob/v6.0.0/action.yml
- https://vite-pwa-org.netlify.app/frameworks/react
- https://vite-pwa-org.netlify.app/guide/service-worker-strategies-and-behaviors
