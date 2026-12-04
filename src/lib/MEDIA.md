# Local photos and videos

`importFiles` accepts up to 100 files per batch. Photos may be JPEG, PNG, WebP, or GIF up to 20 MiB each. Videos may be MP4, WebM, or MOV up to 100 MiB each. MIME information is checked against container signatures before hashing. Exact duplicates keep the existing record and skip decoding.

`prepareMedia(blob, fileName)` returns `mediaType`, canonical `mimeType`, original dimensions, a preview Blob, and optional `capturedAt` / `duration`. `duration` is in seconds and is omitted when the browser cannot report a finite value. New `PhotoRecord` objects save these fields; older records without `mediaType` remain images.

Video import uses the browser's actual decoder, waits for metadata, and seeks to a frame near the beginning. It creates a JPEG poster with a maximum dimension of 1280 px while the video stays paused. It never calls `play()`. Container support does not guarantee codec support: a failed decoder produces an error suggesting a H.264/AAC MP4. Browsers without a video decoder cannot import or restore new video originals. Temporary video URLs and decoder resources are released on both success and failure.

The original Blob and SHA-256 remain unchanged. ZIP exports include original video bytes, metadata, and relationships. Restores verify checksums and decode media before the write transaction, regenerate previews, preserve newer local duplicates, and apply the per-file limits. The existing overall archive limit remains 512 MiB.

## Full and selected ZIP exports

```ts
declare function exportArchive(options?: {
  photoIds?: readonly string[];
  onProgress?: (complete: number, total: number) => void;
}): Promise<Blob>;
```

Omit `photoIds` for a full backup. Pass selected item IDs, or the IDs returned by `collectionPhotos`, to export a selection or album. Empty selections and missing originals fail explicitly. Selection exports read only the requested media records, include relevant cat profiles and collections, and remove references to originals outside the selection. Cats used by a retained collection's rules are included too; smart rules remain intact. A broken rule with a missing cat is frozen to its selected members rather than broadened. Cover references outside the selection are removed. Credentials, preferences, and automation settings are never exported.

Originals flow through `Blob.stream()` and `ZipPassThrough`; export does not read each entire video into an ArrayBuffer. ZIP output is accumulated as Blob parts, with a 512 MiB upper bound. **The finished ZIP still needs backing storage in the browser. This is not a streaming disk export, and a 512 MiB backup has not been validated on phones.** Large restores also materialize the ZIP, expanded contents, and prepared media. Prefer smaller album/selection backups and retain downloaded originals when space or memory is limited.

An OPFS temporary-file sink is intentionally deferred. Removing the backing entry can invalidate the returned File ([File System API reference](https://developer.mozilla.org/en-US/docs/Web/API/FileSystemFileHandle/getFile)), while leaving temporary ZIPs consumes the same origin quota as originals. A future native Android implementation should stream ZIP output into a user-selected document destination and keep the current manifest and checksum semantics for migration. The web API returns a self-contained ZIP Blob without a hidden temporary-file cleanup contract.

## On-device intelligence and migration privacy

`PhotoDialog` creates a video element only while open, with native controls, `playsInline`, `preload="metadata"`, a poster, and no autoplay. The current AI implementation in `src/local-ai.worker.ts` runs a quantized TinyCLIP ONNX model through Transformers.js in a dedicated browser worker. It analyzes `photo.preview`; a video therefore contributes one poster frame, not motion, speech, audio, or the complete clip. Fixed-prompt tag suggestions remain unconfirmed, and normalized 512-dimensional embeddings support local semantic ranking. This model does not identify individual cats or generate captions.

Intelligence starts disabled. Explicit enabling downloads 32,646,737 bytes of pinned public model, tokenizer, and WASM assets from the allowlisted Cloudflare asset host. Originals, previews, and search text are not uploaded for inference. Once the public assets are cached, the model library is restricted to those cached assets. Queue processing runs only while the app is open. Cloudflare serves public files; Cloudflare AI/D1 bindings have been removed and the legacy APIs return 410.

This is an implemented, typechecked checkpoint. Actual model initialization, inference, performance, and offline behavior still need real Chrome/Android acceptance testing; unit tests are not evidence of a successful device inference run.

ZIPs preserve manual metadata, tag decisions, and analysis provenance. Historical `source: 'cloud'` observations may be present in older archives and are retained as history, not executed. Model downloads, local embeddings, queue state, and device settings are excluded from exports. An Android migration should restore originals/relationships and regenerate embeddings locally; it should not upload the archive for inference.

Tests in `tests/local/media.test.ts` mock browser metadata/frame decoding to verify state, originals, limits, cleanup, and recovery. They do **not** establish actual browser codec compatibility. Real MP4/WebM/MOV playback requires browser/device QA.

References: [HTML media events](https://developer.mozilla.org/en-US/docs/Web/API/HTMLMediaElement), [WebM container and DocType](https://www.webmproject.org/docs/container/).
