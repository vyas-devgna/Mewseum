# Deployment and PWA behaviour

## GitHub Pages

Repository: `vyas-devgna/Mewseum`  
Target URL: `https://vyas-devgna.github.io/Mewseum/`  
Workflow: `.github/workflows/pages.yml`

Before the first publication, the repository's **Settings → Pages → Build and deployment → Source** must be **GitHub Actions**. The repository's Actions settings must also permit the official actions used below. Source control access alone does not establish permission to change repository administration settings.

The workflow checks pull requests and pushes to `main`. A successful push or manual run on `main` uploads `dist` and deploys it to the `github-pages` environment. Pull requests build and test but cannot publish. The deploy job alone receives `pages: write` and `id-token: write`; the normal build job has `contents: read` only. Checkout does not persist credentials.

### Why the workflow does not force-enable Pages

The official `actions/configure-pages` input documents that `enablement: true` requires a token other than the standard `GITHUB_TOKEN`. A suitable GitHub App needs administration and Pages write permissions; an appropriately scoped personal token is another supported route. The workflow deliberately uses normal Pages deployment permissions and gives a clear setup error when Pages is disabled.

If the first run fails at **Check Pages configuration**, select **GitHub Actions** in the repository's Pages settings and rerun the failed workflow. Do not add a personal token to the source or broaden unrelated permissions as a workaround.

Official reference: https://github.com/actions/configure-pages/blob/v6.0.0/action.yml

### Action versions

These official release tags and commit references were resolved through GitHub on 4 December 2026. Workflows pin the full immutable commit SHA.

| Action | Release | Commit |
| --- | --- | --- |
| `actions/checkout` | v7.0.1 | `3d3c42e5aac5ba805825da76410c181273ba90b1` |
| `actions/setup-node` | v7.2.0 | `8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce` |
| `actions/configure-pages` | v6.0.0 | `45bfe0192ca1faeb007ade9deae92b16b8254a0d` |
| `actions/upload-pages-artifact` | v5.0.0 | `fc324d3547104276b827a68afc52ff2a11cc49c9` |
| `actions/deploy-pages` | v5.0.1 | `368f82528645a54fb793d4d04e342629a3f51346` |

## Build path and public configuration

The default production base is `/Mewseum/`, including its capital M. The manifest's identifier, start URL, scope, icons, and service-worker registration use the same path. Local development defaults to `/`.

Set the repository's public Actions variable `VITE_BASE_PATH` when deploying under a different path or a custom root domain. Set `VITE_API_URL` to the supporting API URL if overriding the application's default. These are public build-time values, not secrets. Changing the base path can change the installed application's identity; plan that migration deliberately.

Do not hard-code `/art/...` in UI components. Use `import.meta.env.BASE_URL` so images, icons, and the application work under the repository subpath.

## Service-worker policy

`vite-plugin-pwa` generates the manifest and Workbox service worker. It precaches the application shell, bundled scripts/styles/fonts, and shipped artwork. Private API responses are not registered for runtime caching. Imported photo originals remain in the application's IndexedDB storage, separate from Workbox's build cache.

Registration uses **prompt** mode. A new version waits for a deliberate update action rather than reloading while someone edits or imports. Old build precaches are cleaned after activation; application IndexedDB databases are not part of that cleanup.

The service worker is disabled in the development server to avoid stale development assets. Test the built preview over localhost or deploy over HTTPS. Browser support and installation UI differ; the presence of a manifest does not guarantee that every browser emits an install event.

### UI hook

Import `usePwa` from `src/pwa.ts` and mount it once in the application root. It returns:

- `canInstall`: a browser installation prompt is available.
- `isStandalone`: the app is installed/running in standalone mode.
- `isIOS`: an iPhone/iPad-like browser environment was detected.
- `requiresManualInstall`: no native prompt is currently available and the app is not standalone.
- `install()` / `requestInstall()`: resolves to `accepted`, `dismissed`, or `unavailable`.
- `updateAvailable`, `applyUpdate()`, and `dismissUpdate()`.
- `offlineReady`, `dismissOfflineReady()`, and `registrationError`.

The app should disable **Update** while saving/importing, and offer browser-specific manual installation instructions when no install prompt is available. A dismissed prompt is single-use; the browser controls whether it offers another.

The curator animation has a static image alternative for reduced motion. PWA icons include 192/512 PNGs and a maskable 512 PNG with generous space around the cat illustration.

Reference documentation:

- https://vite-pwa-org.netlify.app/frameworks/react
- https://vite-pwa-org.netlify.app/guide/service-worker-strategies-and-behaviors
- https://docs.github.com/en/pages/getting-started-with-github-pages/using-custom-workflows-with-github-pages

## Cloudflare API is deployed separately

API endpoint: `https://mewseum-api.vyasdevgna.workers.dev`

The frontend workflow needs no Cloudflare token. API source, deployment metadata, schema, and tests live under `worker/`; the initial API was deployed through the connected Cloudflare account. `worker/deploy.mjs` supports a separately authorized deployment using `CLOUDFLARE_API_TOKEN` supplied securely in the environment. Credentials never belong in frontend configuration.

Consult `docs/cloud-api.md` and `/v1/capabilities` before enabling UI actions. The current deployment has D1 metadata sync and optional image analysis; R2 is not activated, so **original photo backup is unavailable**. Metadata sync must never be labelled as a complete photo backup.

Changing the frontend's hosted origin also requires updating the Worker's allowed-origin configuration. GitHub Pages paths share the `https://vyas-devgna.github.io` origin; CORS origin rules do not include the `/Mewseum/` path. Authentication remains necessary because CORS alone does not authorize access.

## Verification checklist for a release

1. Run type checks, local data tests, Worker tests, and the production build.
2. Confirm the generated manifest uses the intended base path and that both icon sizes load.
3. Open the production build in a supporting browser, let precaching finish, and confirm the app shell reopens offline.
4. Import a picture, reload, export it, and check that its original bytes survive.
5. Confirm cloud requests are not present in Workbox caches and that capability-dependent actions are correctly labelled.
6. Publish only from a successful `main` build and inspect the resulting Pages deployment URL.

Install and offline checks must be exercised in a real browser. A successful TypeScript build alone does not establish those behaviours.
