# Mewseum

A beautifully kept home for every cat you love. Mewseum is a mobile-friendly, installable photo-archive PWA with an editorial cream-and-espresso design, deliberate photo imports, cat profiles, collections, and a small animated curator.

**Development release:** this repository contains the first working product foundation. It is not a claim of universal cat recognition, guaranteed background photo backup, or production-scale validation.

## App and supporting API

- GitHub Pages deployment target: **https://vyas-devgna.github.io/Mewseum/**
- Cloudflare API: **https://mewseum-api.vyasdevgna.workers.dev**
- API health: `/v1/health`
- Runtime capability flags: `/v1/capabilities`

The Pages URL is published by the repository's Actions workflow once Pages is enabled with **GitHub Actions** as its source. Consult the workflow run and deployment status for the current published commit.

## What the release is built around

- Original photo blobs stored locally in IndexedDB, with SHA-256 duplicate handling and separate previews.
- Cat profiles, captions, favourites, tags, collections, and metadata search.
- Archive export/import with original files and a manifest.
- Private recovery-key vaults for optional cloud metadata sync.
- Opt-in descriptive image suggestions through Cloudflare Workers AI when the API reports that capability.
- A web manifest, standalone display mode, install helper, and a service worker that precaches the application shell and shipped artwork.
- Original imagegen demonstration photography and a real looping GIF, with a reduced-motion still image.

The sample cats Biscuit and Miso are generated demonstration artwork. They are labelled separately from a personal collection and do not demonstrate learned cat-identity accuracy. See [artwork provenance](docs/asset-provenance.md).

## Storage and intelligence: precise current boundaries

**Local originals are not a cloud backup.** Browser storage can be cleared or evicted, so export an archive for a separate durable copy. Installing the PWA does not change that distinction.

The deployed Cloudflare account does not currently have R2 activated. Consequently, the API reports **`originalBackup: false`**. Metadata synchronization can preserve supported records, but the original photo files remain on the device. The Worker includes bounded R2 support for a later configured deployment; no R2 activation or billing upgrade is implied by the source code.

Cloud image analysis is explicitly requested and produces descriptive suggestions. The current API does not provide individual-cat biometric identification or image-embedding semantic search. Confirmed user metadata remains authoritative. The service is not described as zero-knowledge end-to-end encrypted storage.

See [Cloudflare API documentation](docs/cloud-api.md) for authentication, quotas, exact routes, and current capabilities.

## Local development

Use Node.js 24 and the committed npm lockfile.

```sh
npm ci
npm run dev
```

The development server uses `/` by default. To exercise the Pages path:

```sh
VITE_BASE_PATH=/Mewseum/ npm run build
npm run preview
```

Open the preview at `/Mewseum/`. Service-worker registration is disabled in the development server; validate offline/install behaviour against a production build on HTTPS or localhost.

### Public build configuration

| Variable | Purpose |
| --- | --- |
| `VITE_BASE_PATH` | Application path; production defaults to `/Mewseum/`, local development to `/` |
| `VITE_API_URL` | Public supporting API URL; contains no secret |

All `VITE_` variables are embedded in browser code. Access tokens, recovery keys, and Cloudflare deployment credentials must never be placed in these variables.

## Checks

```sh
npm run typecheck
npm test
node --test worker/test/*.test.mjs
npm run build
```

The GitHub Actions workflow runs these checks before publishing. Pull requests are checked without receiving Pages deployment permissions.

## Install and updates

On supporting browsers, the app's install action opens the browser's install prompt. Other browsers may expose installation in their browser menu. On iPhone/iPad, open the site in Safari and use the Share menu's **Add to Home Screen** action.

App updates are offered as a deliberate reload. The service worker manages build assets only; an update does not delete the photo database. Save or finish an import before accepting an update.

Offline access covers the cached app and locally saved records/files. Cloud synchronization and image analysis still need a network connection. This PWA does not silently scan the entire camera roll or promise continuous work while the browser is closed.

## Design and implementation

React 19, TypeScript, Vite, Tailwind CSS, and React Aria/BoardUI provide the UI foundation. The project follows the user's [UI Libraries skill](https://github.com/vyas-devgna/ui-libraries-skill), using a consistent primitive system and custom photograph/exhibition compositions.

Cloudflare Workers and D1 support the optional cloud features. The frontend is deployed through GitHub Pages and GitHub Actions; it does not require Cloudflare to serve the static application.

See [deployment instructions](docs/deployment.md) for first-time Pages setup, action pins, PWA scope, and API deployment separation.
