# Mewseum — native Android handoff for Codex

**Checkpoint date:** 4 December 2026  
**Repository:** https://github.com/vyas-devgna/Mewseum  
**Current app:** https://vyas-devgna.github.io/Mewseum/  
**Starting point:** the commit containing this document on `main`.

## 1. What the user wants

Continue Mewseum as a **real native Android app**: a premium, cute, fast home for a cat lover’s photos and videos. Preserve the current visual identity and collection features, use Android’s native capabilities, and make organization intelligent without sending personal content to a server.

The user’s explicit requirements take precedence over earlier architecture experiments:

- Mobile first, warm and playful, with a coherent illustrated identity rather than a generic dashboard.
- Proper photo/video albums, cat profiles, favorites, useful search, and smooth browsing.
- A fresh installation starts with **zero photos, zero videos, and no sample cat profiles**.
- Skippable onboarding; a cat name and local AI are optional. No account is required.
- **All AI runs on the phone. No Cloudflare AI or cloud inference.** Cloudflare is only for public asset delivery and optimization.
- Keep actual source and assets in this GitHub repository. GitHub Actions already deploys the web app to Pages.
- Continue with Kotlin/Jetpack Compose rather than packaging the PWA inside a WebView.

This commit is a web/PWA checkpoint and a migration specification. **There is no Android Gradle project, APK, signed release, or Play Store submission yet.**

## 2. Start here

Read these files before coding:

1. `AGENTS.md` — web/native scope and project rules.
2. `README.md` — current behavior, setup, boundaries, and commands.
3. `src/types.ts` — media, cat, and collection contracts.
4. `src/lib/library.ts`, `images.ts`, `search.ts`, and `archive.ts` — data rules that must survive the migration.
5. `src/lib/MEDIA.md` — duplicate handling, codecs, storage, ZIP behavior.
6. `src/local-ai.shared.ts`, `src/local-ai.worker.ts`, `src/local-ai.ts`, and `docs/local-ai.md` — exact model files, preprocessing integration, queue, and inference limits.
7. `src/App.tsx` and `src/components/mewseum/` — onboarding and feature reference.
8. `src/index.css`, `src/fonts.css`, `docs/design.md`, and `docs/asset-provenance.md` — visual identity and art provenance.
9. `docs/deployment.md` and `docs/cloud-api.md` — current deployment and retired server behavior.

Run the existing web checks before changing shared contracts:

```sh
npm ci --ignore-scripts
npm run typecheck
npm test
node --test worker/test/*.test.mjs
npm run build
```

Use Node.js 24. The install command avoids downloading the unused Node-native ONNX dependency; the PWA uses a web runtime. Work from a native-development branch, such as `feature/android-native`, and add an `android/` project without breaking the existing web workflow. Pin compatible Android dependencies using current official releases and a version catalog; do not copy guessed version numbers from this document.

## 3. What exists today

| Area | Implemented checkpoint | Native continuation |
| --- | --- | --- |
| Onboarding | Three skippable steps, optional cat name, local AI off by default, zero saved media | Native Compose flow with durable completion and process-death recovery |
| Gallery | Image previews, video posters, media filters, dates, favorites, batches of 40 | Paging, bounded thumbnail memory, native gestures and lifecycle |
| Cat profiles | Names, aliases, notes, optional cover, manual assignment | Room relations and native editors |
| Albums | Manual membership, smart rules, explicit inclusions/exclusions, multi-selection | Preserve exact rule semantics and clear album-vs-library removal |
| Details | Caption, tags, source link, favorite, cat assignment, suggestion review | Native sheet/detail navigation and undoable editing |
| Video | Retained original, duration, poster, controlled playback with no autoplay | Native playback, codec/error handling, lifecycle release |
| Search | Metadata retrieval and explicit optional local embedding search | Local text index plus measured vector retrieval |
| Import/export | Checksummed originals; full or selected ZIP v1 export; additive validated restore | Native streaming migration bridge and robust storage ownership |
| AI | TinyCLIP worker, explicit download, local queue/cache/embeddings, tag suggestions | Native runtime compatibility and measured performance are still to build |
| Phone integration | PWA install/update handling, camera inputs, outbound sharing where supported | Native share receiver, Photo Picker, background scheduling, optional widgets later |
| Cloudflare | Public pinned model/runtime CDN only | Retain this boundary; no private content endpoints |

The PWA does **not** implement inbound Web Share Target, native background indexing, native widgets, or a native MediaSession integration. Do not list those as completed features.

## 4. Recommended native structure

Use Kotlin, Jetpack Compose, a customized Material component foundation, coroutine-based repositories, and ViewModels exposing immutable UI state. Start with a practical single application module and clear packages; extract Gradle modules only when they solve a real ownership or build problem.

Suggested areas under `android/`:

- `app` / navigation / theme / onboarding.
- `data` / Room database / repositories / file store / preferences.
- `media` / import / thumbnails / playback / sharing.
- `albums` / cats / metadata search.
- `intelligence` / model download / preprocessing / inference / indexing.
- `archive` / ZIP v1 import and export.
- `workers` / persistent jobs / cancellation and progress.

Room is the recommended local structured store; DataStore is a proposed preference store. Store originals as app-owned files, not large database BLOBs. Keep thumbnail caches disposable and regenerate them from originals. Android’s Photo Picker grants access to selected media; WorkManager provides persistent scheduling across app restarts/reboots. These platform tools do not remove the need to handle cancellation, quotas, storage failures, and unavailable source URIs. [1][2][3]

Keep private content out of analytics, crash attachments, network logs, and cloud backup by default. Decide Android backup/data-extraction rules explicitly so an OS default does not silently contradict the local-only product promise. Public model downloads are the only required application network operation. Export remains a deliberate user action.

## 5. Data model and storage invariants

Translate the current contracts, preserving meaning rather than copying browser storage implementation:

| Native record | Source and required meaning |
| --- | --- |
| Media | `PhotoRecord`: stable ID, original SHA-256, file name, MIME/type, byte size, dimensions, optional duration/capture date, import/update timestamps, local path, caption, favorite, source link |
| Cat | `CatProfile`: ID, name, nickname, aliases, note, cover reference, timestamps |
| Collection | `CollectionRecord`: ID, name, description, color, timestamps, optional rule |
| Membership | Media-to-cat relations and explicit collection inclusions/exclusions |
| Tag | Separate confirmed, suggested, and rejected state; never flatten these together |
| Analysis | Model/version, analysis time, result provenance and state |
| Embedding | Media ID/hash, model/preprocessing version, vector and indexed time; regenerable |
| Job | Stable work key, phase, attempts, error, progress and cancellation state |

Enforce these invariants:

- An exact duplicate preserves the existing record and user edits. SHA-256 is computed over **unchanged original bytes**.
- Never infer a capture date or a cat’s identity from a filename. Missing metadata stays missing.
- Removing an item from an album does not remove the original from the library.
- Manual cat assignments, confirmed tags, captions, and dismissed suggestions survive reindexing.
- Collection rules retain the current all-selected-filter semantics plus explicit inclusions/exclusions. Read `collectionPhotos()` for the exact behavior; do not casually rewrite it as OR matching.
- Storage changes are recoverable: copy to a temporary file, validate and hash, publish the owned file, then commit metadata with cleanup/recovery for interrupted operations. A database transaction alone cannot make a filesystem write atomic.
- Keep an original until its replacement or export has been verified. Cache eviction must never delete originals.
- Browser `storageStatus`, `cloudId`, and legacy cloud analysis fields are compatibility data, not permission to reconnect cloud services.

## 6. Import, playback, and Android integration

### Selection and ownership

Use the Android Photo Picker for intentional image/video selection, with the documented fallback on unsupported devices. The user should not have to grant the entire gallery just to add selected memories. The picker may return cloud-provider-backed content, so handle delayed reads, cancellation, and failures. [1]

Recommended initial policy: copy selected originals into app-owned storage so the album is independent of temporary URI access. Stream reads and hashing; avoid holding complete videos in memory. If adding an optional linked-media mode later, implement persistable access and missing-source recovery as a distinct storage policy.

For native inbound sharing, implement `ACTION_SEND` and `ACTION_SEND_MULTIPLE` for images/videos. Treat incoming content URIs as temporary capabilities, copy/validate promptly, deduplicate, and show an import result. Do not trust a supplied name/MIME or dereference arbitrary paths. For outgoing sharing, provide scoped content URIs through a FileProvider and grant temporary read access.

### Capture and playback

Begin with supported system capture intents or an explicitly designed CameraX flow; request camera/audio permission only when that action needs it. Never upload captured media for conversion. Use a native video player such as Media3 after checking its current integration guidance. Release player/decoder resources when leaving the screen. Keep the gallery poster-only and autoplay off.

The web checkpoint accepts JPEG, PNG, WebP, GIF, and browser-decodable MP4/WebM/MOV. It limits photos to 20 MiB, videos to 100 MiB, and a batch to 100 files; HEIC currently needs JPEG conversion. Native support can improve this after actual decoder tests. Preserve original bytes even when previews need orientation correction or resizing. Do not assume a container extension guarantees codec support.

### Background work

Use unique, idempotent WorkManager jobs for persistent indexing and model preparation. Keep individual tasks bounded, checkpoint progress, handle cancellation, and recover after process death. Apply battery/network constraints appropriately: public downloads can need a network; inference over already cached data should not. Respect current Android limits for long-running/foreground work and notifications; verify current platform rules before implementation. Background scheduling is not a guarantee of immediate execution. [2]

Native shortcuts, a favorite-cat widget, a local memory reminder, and MediaSession controls are later enhancements after reliable storage/import/migration. Do not request notification permission during the basic album setup.

## 7. Local intelligence: port carefully

The exact current model is:

```text
onnx-community/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M-ONNX
revision: 9463a9c508a344c837ffefe9d724f3827bf2dc79
weights: onnx/model_quantized.onnx
weights size: 24,281,512 bytes
weights SHA-256: 10921310ddef06557ec1598d1260470a0a4db53f70ffe0deb60b946dcad6d27a
embedding dimensions: 512
```

The PWA uses Transformers.js 4.3.2 and ONNX Runtime Web `1.31.0-dev.20260914-8d85527a0`. Its pinned model/tokenizer/runtime artifacts total **54,840,463 decoded bytes, approximately 55 MB**, excluding app code. This is the **web** download budget. A native runtime is different; calculate the native APK and optional model-download sizes rather than repeating 55 MB automatically.

First prove that the quantized graph runs correctly using an appropriate current Android ONNX Runtime package. CPU is the baseline. Add acceleration only after verifying the selected graph, operators, device, and output quality; do not promise that a web WebGPU path maps directly to native acceleration. ONNX Runtime’s mobile guidance is the starting point. [4]

Match image preprocessing and tokenizer behavior exactly: resize/crop, channel order, normalization, tokenization, padding, truncation, tensor names/types, and output normalization. Read the pinned configs and build deterministic parity fixtures. Normalize 512-dimensional vectors, reject non-finite/empty results, and compute cosine similarity over normalized vectors.

The current prompts and thresholds in `src/local-ai.shared.ts` are conservative heuristics, not calibrated probabilities. Suggested tags must be visibly reviewable. Keep rejected tags rejected on reanalysis. Video inference describes **one poster frame**, not motion, audio, or the full video. The model does not identify individual cats. A richer local model or sampled-video index is a separate measured feature.

Persist model/preprocessing versions with vectors. Reindex after changes; avoid mixing incompatible vectors. Make download/indexing optional, show actual progress and errors, allow pause/retry, and keep metadata search available with AI disabled. Verify model integrity before activation and use a fixed public allowlist. Private images, previews, captions, search strings, and embeddings must never be sent to the CDN.

## 8. PWA-to-Android migration is a first-class feature

A native app cannot directly read another origin’s browser IndexedDB. The migration bridge is the existing **ZIP v1** export. Build and test this before telling users to move their albums.

Archive layout:

```text
manifest.json
originals/<media-id>.<extension>
```

The manifest contract is defined in `src/lib/archive.ts`:

```json
{
  "format": "mewseum-archive",
  "version": 1,
  "exportedAt": "ISO timestamp",
  "photos": [],
  "cats": [],
  "collections": []
}
```

Each exported photo contains its metadata and `originalPath`; `original` and `preview` browser Blobs are omitted. Previews are rebuilt. Full and selected exports share this format. Selected exports retain the relevant cat/collection metadata and trim references. Preferences, AI model files, embeddings, and queue state are excluded; the native app asks for its own optional AI preference and reindexes.

Native importer requirements:

1. Pick the ZIP through a document picker. Stream entries to a staging area; do not load the complete archive or video set into RAM.
2. Validate format/version, field lengths, record counts, IDs, types, references, paths, actual expanded sizes, and declared checksums. Reject traversal, absolute paths, duplicate/conflicting entries, and unreasonable expansion. The web limits are 512 MiB archive, 4 MiB manifest, 10,000 media, 1,000 cats, and 1,000 collections; preserve compatible limits until deliberately revised.
3. Verify each original’s SHA-256 against its manifest record. Retain the original bytes and supported metadata, including confirmed/rejected tags and dates. Regenerate previews and local indexes.
4. Preserve existing originals and edits for duplicate checksums. Handle ID collisions explicitly and remap every affected relation consistently; do not overwrite unrelated media.
5. Commit a validated migration with recoverable file/database staging. Define unsupported codec behavior clearly. The current browser restore aborts before writes if any original cannot be prepared; do not silently drop files on native import.
6. Report imported, duplicate, skipped/error counts accurately. An interrupted or corrupt restore must not damage the existing library.
7. Provide native export compatible with ZIP v1, or introduce a clearly versioned successor and document interoperability. Do not mark a backup successful before its output stream closes successfully.

The web exporter streams originals into ZIP entries, but its returned Blob and restore still consume browser backing storage/memory. Large phone-scale archives remain unverified. Small album/selection exports are available for migration. Ordinary ZIP tools can always extract unchanged originals.

## 9. Design and performance direction

Use the current phone layout as the reference: Home, Photos, Cats, Collections; a restrained header; a warm canvas; photographic content as the focus; playful hand-lettered accents; and Mimi as a small companion. Native design should feel intentional on Android, including system back, edge-to-edge insets, keyboard handling, and accessible sheets.

Reusable artwork lives in `public/art/`:

- `cat-pile.webp` and `cat-pile-small.webp` — onboarding/empty-state illustration.
- `mimi.gif` and `mimi-still.png` — companion animation and reduced-motion alternative.
- `mimi-icon192.png`, `mimi-icon512.png` — icon references.

All artwork/provenance is described in `docs/asset-provenance.md`. Historical generated cat photos are **not** seed data. The fonts are DM Sans, Nunito, and Caveat; preserve their licensing when bundling native font assets. Use semantic color/type/shape tokens derived from the current theme. Keep the illustration palette calm, avoid generic gradients/glass cards, and reserve expressive animation for small moments.

Performance work must be measured, not asserted:

- Bound image decoder sizes and thumbnail memory. Do not open a decoder/player for every grid item.
- Use stable item keys, paging, and asynchronous IO/inference. Cancel obsolete searches; do not let stale results replace newer queries.
- Cache derived work by original hash plus transformation/model version.
- Test realistic libraries, including long videos, many tags/albums, and at least a low-memory physical phone.
- Measure startup, scrolling, import throughput, inference latency, memory and battery/thermal behavior before claiming optimization.
- Provide useful empty, downloading, paused, offline, unavailable-codec, and low-storage states. Avoid fabricated progress.

## 10. Implementation milestones and acceptance gates

### A. Native foundation and zero-content experience

Create the Gradle project, pin dependencies, apply the visual theme, add navigation and onboarding, and establish Room/DataStore/file repositories. A fresh install and skipped onboarding must both show an empty library. Restarting must not create demo records or repeat completed setup.

### B. Reliable local album parity

Implement picker import, exact duplicates, thumbnails/posters, details/editing, cats, favorites, manual/smart collections, metadata search, sharing, and controlled playback. Verify process death, failed reads, low disk space, and removal semantics. Add data/migration tests and focused Compose tests for meaningful user flows.

### C. ZIP migration and durable exports

Round-trip a real PWA export containing photos, a video, confirmed/rejected suggestions, cats, favorites, and collection exclusions. Verify byte-identical originals, relationships, duplicate preservation, corrupted ZIP rejection, and cancellation recovery. This gate precedes recommending migration to users.

### D. Actual local AI

Prove graph/tokenizer/preprocessing compatibility, then implement opt-in download, persisted indexing, reviewable tags, local visual search, and versioned embeddings. Demonstrate inference offline after a cold restart. Inspect network traffic to confirm only fixed public assets are fetched. Measure low-memory and interrupted-job behavior on physical Android.

### E. Android polish and delivery

Add inbound shares, app shortcuts and other justified integrations, then accessibility, TalkBack, large fonts, rotation/insets, gesture navigation, motion preferences, and lifecycle checks. Add Android CI that runs lint/unit tests and builds a debug APK artifact. Keep release signing credentials outside the repository; a signed release or store upload is a separate explicit delivery step.

## 11. Verification at this checkpoint

Completed:

- Production web build and TypeScript checks passed.
- 45 app/local/historical-client tests passed.
- 18 Worker tests passed: 4 current CDN tests and 14 archived API tests.
- All 18 committed image/GIF assets were uploaded as Git blobs and checked against local Git hashes.
- GitHub Actions successfully deployed the preceding source checkpoint; the workflow on this commit is the authority for the latest deployment status.
- Live Cloudflare capabilities confirm cloud inference, metadata sync, and user-data storage are disabled. Full pinned model/runtime downloads matched their expected hashes.
- Browser spot-checks opened Home, Photos, Cats, and Collections; Mimi rendered, the gallery had no horizontal overflow, and a collection sheet opened/dismissed. This was the 520px app layout in a desktop viewport. Import/playback/archive and fresh-onboarding UI checks were not completed.

Not established:

- Real browser image/text inference or cached offline inference after restart.
- Physical Android import/codec compatibility, installed-PWA behavior, performance, memory, or battery usage.
- Large phone-scale archive restore reliability.
- Any native Android implementation, APK, native model benchmark, or Play release.

Automated mocks and a successful web build do not close those gaps. Record observed devices, OS/browser versions, datasets, commands, and outcomes as native work proceeds.

Native accessibility follow-up: some current web controls are smaller than desirable phone targets (gallery favorites measured 32×32px, mood filters 36px high, header controls 40px). Use appropriately sized native touch targets and validate TalkBack/focus rather than copying those measurements.

## 12. Infrastructure boundaries

Public CDN: `https://mewseum-api.vyasdevgna.workers.dev`. Active entry: `worker/src/index.mjs`. No AI/D1/R2 bindings or cron triggers are active. The old analyze/vault/library routes return 410 without reading bodies. An old D1 database and unused secret remain detached/unused; resource cleanup is not a prerequisite for native development.

Do not reconnect `src/cloud.ts`, `src/automation.ts`, or `worker/archive/legacy-vault.mjs`. They are historical reference/regression material. Keep the Pages workflow functional while adding Android CI separately. No Cloudflare credentials belong in the APK or web bundle; fixed public downloads need none.

## 13. Copyable Codex starting prompt

> Continue `vyas-devgna/Mewseum` as a native Android cat photo/video album. First read `AGENTS.md`, `docs/ANDROID_NATIVE_HANDOFF.md`, `README.md`, the media/archive contracts, local AI documentation, and design/provenance files. Create a Kotlin/Jetpack Compose project under `android/` on a native-development branch while preserving the working PWA and Pages workflow. Start with milestone A, then implement reliable media/album parity and ZIP v1 migration before advanced features. Use local Room metadata, app-owned original files, native picker/sharing/playback, and measured on-device inference. Keep fresh installs at zero media, onboarding skippable, cat creation optional, and AI off until chosen. Cloudflare is only a public model CDN; never upload private media, metadata, embeddings, or searches and never reconnect archived cloud APIs. Reuse Mimi/art and the warm visual identity with native components. Run meaningful tests and produce a debug APK when the native foundation is ready. Report actual implementation/testing evidence and remaining gaps; do not claim successful inference or physical-device performance from mocks or a web build.

## Primary platform references

Consult these current official sources and verify dependency/API details at implementation time:

1. Android Photo Picker: https://developer.android.com/training/data-storage/shared/photo-picker
2. Android persistent background tasks / WorkManager: https://developer.android.com/develop/background-work/background-tasks/persistent
3. Android Room local persistence: https://developer.android.com/training/data-storage/room
4. ONNX Runtime mobile: https://onnxruntime.ai/docs/get-started/with-mobile.html

These pages were checked during this handoff. The architecture choices and milestone ordering above are project recommendations, not claims that a native implementation already exists.
