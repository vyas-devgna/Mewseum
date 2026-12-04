# Local photos and videos

`importFiles` accepts up to 100 files per batch. Photos may be JPEG, PNG, WebP, or GIF up to 20 MiB each. Videos may be MP4, WebM, or MOV up to 100 MiB each. MIME information is checked against container signatures before hashing. Exact duplicates keep the existing record and skip decoding.

`prepareMedia(blob, fileName)` returns `mediaType`, canonical `mimeType`, original dimensions, a preview Blob, and optional `capturedAt` / `duration`. `duration` is in seconds and is omitted when the browser cannot report a finite value. New `PhotoRecord` objects save these fields; older records without `mediaType` remain images.

Video import uses the browser's actual decoder, waits for metadata, and seeks to a frame near the beginning. It creates a JPEG poster with a maximum dimension of 1280 px while the video stays paused. It never calls `play()`. Container support does not guarantee codec support: a failed decoder produces an error suggesting a H.264/AAC MP4. Browsers without a video decoder cannot import or restore new video originals. Temporary video URLs and decoder resources are released on both success and failure.

The original Blob and SHA-256 remain unchanged. ZIP exports include original video bytes, metadata, and relationships. Restores verify checksums and decode media before the write transaction, regenerate previews, preserve newer local duplicates, and apply the per-file limits. The existing overall archive limit remains 512 MiB.

`PhotoDialog` creates a video element only while open, with native controls, `playsInline`, `preload="metadata"`, a poster, and no autoplay. Cloud suggestions use that poster image; they describe a single frame, not motion, audio, or the complete video. Original cloud backup availability is a separate capability.

Tests in `tests/local/media.test.ts` mock browser metadata/frame decoding to verify state, originals, limits, cleanup, and recovery. They do **not** establish actual browser codec compatibility. Real MP4/WebM/MOV playback requires browser/device QA.

References: [HTML media events](https://developer.mozilla.org/en-US/docs/Web/API/HTMLMediaElement), [WebM container and DocType](https://www.webmproject.org/docs/container/).
