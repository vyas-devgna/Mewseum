# Mewseum

A cute, mobile cat photo and video album. The current app is an installable React PWA with local storage, cat profiles, albums, a small animated companion named Mimi, and optional on-device intelligence.

- **App:** https://vyas-devgna.github.io/Mewseum/
- **Source:** https://github.com/vyas-devgna/Mewseum
- **Continue as native Android:** [Codex handoff](docs/ANDROID_NATIVE_HANDOFF.md)

## Current checkpoint

Fresh installs start with **zero photos, zero videos, and no sample cat profiles**. Three short onboarding steps introduce the app, allow an optional first cat name, and offer an optional local AI download. Setup can be skipped. AI is off until the user chooses it.

The mobile interface uses a warm cream, rose, and butter palette, bottom navigation, large touch targets, bottom sheets, original cartoon artwork, and Mimi’s blink GIF. Reduced-motion preferences show a still image. Historical generated photo assets remain in the repository for reference; they do not populate a new library.

### Albums and media

- Import images and videos, retain original bytes, create smaller gallery previews, and detect exact duplicates using SHA-256.
- Browse by media type, date, cat, favorites, or collection. The grid uses image previews and video posters, with batches of 40 items.
- Create cat profiles, manual albums, and smart collections. Select several memories to add to an album, remove from an album, favorite, or export.
- Edit captions, tags, source links, and cat assignments. Suggested tags remain reviewable and separate from user-confirmed tags.
- Search stored metadata; optional local visual search uses image/text embeddings.
- Open videos with native playback controls and no autoplay. Capture through supported browser camera inputs and share originals through a supported native sharing sheet.
- Export the full library or a selection as a ZIP, and restore validated archives. Originals and their relationships are preserved.

### Local intelligence and Cloudflare

**No Cloudflare AI, cloud inference, or cloud library synchronization is used by the current app.** Cloudflare serves only fixed public model/runtime assets and health/capability responses. Retired private API routes return HTTP 410; the deployed Worker has no AI, D1, or R2 binding.

The optional TinyCLIP model runs in a browser Web Worker through Transformers.js. Pinned model and runtime files total **54,840,463 bytes (about 55 MB)**, excluding app files; compressed network transfer can be smaller. Once cached, the intended inference path is local. The persisted queue runs while the app is open and can be paused or retried. Video analysis uses one poster frame, not motion, speech, or the complete clip. Cat identity remains manually assigned.

The implementation, numerical tests, public CDN downloads, and production build have been checked. **Real browser inference, low-memory phone behavior, and physical Android performance remain unverified.** See [local AI details and acceptance checks](docs/local-ai.md). Do not treat this checkpoint as a completed native Android app or a verified AI release.

## Development

Use Node.js 24 and the committed lockfile:

```sh
npm ci --ignore-scripts
npm run dev
```

`--ignore-scripts` avoids downloading an unused Node-native ONNX Runtime dependency during installation; the browser uses its pinned web runtime. It is also used by CI.

```sh
npm run typecheck
npm test
node --test worker/test/*.test.mjs
npm run build
```

At this checkpoint, 45 app/local and historical client tests and 18 Worker tests passed (4 current CDN tests plus 14 archived API tests). The production build passed. These checks cover implementation behavior, not physical-device certification.

The development server uses `/`. Production defaults to `/Mewseum/`. To inspect the production build:

```sh
npm run build
npm run preview
```

Open `/Mewseum/` on the preview host. Service workers are disabled in development, so offline/install testing requires a production build on localhost or HTTPS.

## Import and archive boundaries

| Media | Formats | Per-file limit |
| --- | --- | --- |
| Images | JPEG, PNG, WebP, GIF | 20 MiB |
| Videos | MP4, WebM, MOV, with a codec the browser can decode | 100 MiB |

Imports accept up to 100 files per batch. HEIC requires a JPEG export. File signatures and decoding are checked; file extensions alone do not establish compatibility. There is no video transcoding service.

ZIP v1 preserves originals, checksums, captions, tags, cats, and collection relationships. Selected exports include relevant metadata only. Preferences, model files, embeddings, and local queues are excluded; a native app should reindex after migration. The nominal archive ceiling is 512 MiB, with a 4 MiB manifest limit. Export streams source blobs into ZIP entries, but the resulting archive and restore still consume browser memory/storage; large phone-scale restores are unverified. Restore validates and prepares every file before committing, so an unsupported codec aborts the whole restore. Originals can still be extracted using an ordinary ZIP tool.

Browser storage is not a separate backup. Export a ZIP to keep a durable copy or migrate to Android. The app offers a persistent-storage request where supported.

## Deployment and continuation

The repository’s [GitHub Actions workflow](.github/workflows/pages.yml) validates pushes and deploys `main` to GitHub Pages. Pages has already deployed successfully through Actions. Pull requests run checks without publishing. Cloudflare’s public CDN is deployed separately and needs no credential in the frontend.

Native Android development should start from [ANDROID_NATIVE_HANDOFF.md](docs/ANDROID_NATIVE_HANDOFF.md). It describes Kotlin/Jetpack Compose, local persistence and media ownership, on-device inference, ZIP migration, Android integrations, milestones, and acceptance checks. There is no Kotlin project or APK in this checkpoint.

## Implementation references

- [Android/Codex handoff](docs/ANDROID_NATIVE_HANDOFF.md)
- [Deployment and PWA behavior](docs/deployment.md)
- [Local intelligence](docs/local-ai.md)
- [Cloudflare public CDN and retired APIs](docs/cloud-api.md)
- [Media/storage implementation](src/lib/MEDIA.md)
- [Design](docs/design.md) and [artwork provenance](docs/asset-provenance.md)
- User-requested [UI Libraries skill](https://github.com/vyas-devgna/ui-libraries-skill)

The web app uses React 19, TypeScript, Vite, Tailwind CSS, and React Aria/BoardUI. Installed source-owned primitives are extended for real application behavior. Native Android should carry over the visual identity and data rules using native Compose components.
