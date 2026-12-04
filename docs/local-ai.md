# On-device intelligence checkpoint

## Current status

This is an implemented browser PWA checkpoint for the next Android development stage. TypeScript validation and local numerical/CDN tests cover the new modules. **A complete model download followed by real browser inference, offline restart, and performance on a physical Android phone still require acceptance testing.** Do not describe the local AI as device-validated until those checks pass.

The model is real TinyCLIP, not a keyword or filename substitute. `src/local-ai.worker.ts` loads a quantized ONNX model with Transformers.js 4.3.2, obtains image/text embeddings, computes local cosine similarity, and proposes a small set of descriptive tags. The UI must keep all generated tags unconfirmed. There is no individual cat identification, face recognition, OCR, video understanding, caption generation, or background execution after the PWA closes.

## Privacy and execution

- Everything personal stays in browser storage: originals, JPEG previews, video poster frames, labels, captions, and visual search queries.
- The only intelligence network requests are GET requests for fixed public model/runtime files after explicit enable/download consent.
- After these files are cached, Transformers.js has `allowRemoteModels = false`. Its custom fetch function serves only the local cache. The model uses a dedicated Web Worker, with single-threaded WASM by default so it does not require cross-origin isolation on GitHub Pages.
- `enable({ preferWebGPU: true })` optionally attempts WebGPU, with initialization fallback to WASM. This option is not required by the UI and remains device-dependent.
- A video is represented by its imported JPEG poster. It is one frame, not temporal analysis or audio processing.
- The queue is persisted in IndexedDB and resumed while the app is open. Errors and timeouts pause work until a user retries. Closing the app stops its worker.
- Browser Cache Storage holds public model files; IndexedDB holds local image vectors. Browser eviction can remove either. Export originals/metadata separately; a model cache is not a media backup.

## Fixed model and exact download budget

| Component | Pin | Bytes |
| --- | --- | ---: |
| TinyCLIP quantized weights | `onnx/model_quantized.onnx` | 24,281,512 |
| Tokenizer | `tokenizer.json` | 3,642,073 |
| Model configuration | `config.json` | 850 |
| Image processor configuration | `preprocessor_config.json` | 468 |
| Tokenizer configuration | `tokenizer_config.json` | 726 |
| ONNX Runtime WASM | `ort-wasm-simd-threaded.asyncify.wasm` | 26,861,777 |
| ONNX Runtime loader | `ort-wasm-simd-threaded.asyncify.mjs` | 53,057 |
| **Total public intelligence files** | Excludes app JavaScript | **54,840,463** |

Model repository: [onnx-community/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M-ONNX](https://huggingface.co/onnx-community/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M-ONNX/tree/9463a9c508a344c837ffefe9d724f3827bf2dc79).

Immutable model revision: `9463a9c508a344c837ffefe9d724f3827bf2dc79`.

Model SHA-256: `10921310ddef06557ec1598d1260470a0a4db53f70ffe0deb60b946dcad6d27a`. A full GET through the deployed CDN returned 24,281,512 bytes and matched this hash. The browser checks it before caching the first weights download.

Transformers.js dependency: `@huggingface/transformers@4.3.2`.

ONNX Runtime web asset version: `1.31.0-dev.20260914-8d85527a0`. These exact assets are dependencies of the installed Transformers.js release; the CDN never follows `latest`.

The decoded artifact budget is about **54.84 MB / 52.3 MiB**, before app JavaScript and browser cache overhead. HTTP compression can reduce network transfer, so compressed HEAD lengths are not used as the file-integrity budget. Runtime memory is larger than the download and must be measured on target phones.

### Public CDN

Origin: `https://mewseum-api.vyasdevgna.workers.dev`

Model base:
`/models/onnx-community/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M-ONNX/resolve/9463a9c508a344c837ffefe9d724f3827bf2dc79/`

Runtime base:
`/runtime/onnxruntime-web/1.31.0-dev.20260914-8d85527a0/`

Responses use immutable one-year public caching and credential-free public CORS. The Cloudflare Worker only fetches enumerated assets from the exact repository revision or exact runtime package version. It never accepts an arbitrary URL or proxies a user's request headers/body. Requests containing query parameters or Authorization are rejected. Upstream failures are not cached.

Live Cloudflare has no AI or D1 binding. Retired `/v1/analyze`, vault, library, and photo routes return HTTP 410 without parsing bodies. D1 remains as an unused historical resource, not attached to the CDN. An unused historical salt secret remains because deletion was rejected by automatic approval review; no active code references it.

## Integration contract

`useLocalIntelligence(): LocalIntelligence` is exported from `src/local-ai.ts`.

```ts
{
  enabled: boolean;
  autoAnalyze: boolean;
  status: {
    phase: 'disabled' | 'loading' | 'ready' | 'processing' | 'paused' | 'error';
    progress: number | null;       // 0–100 while preparing model files
    downloadedBytes: number;
    totalBytes: number;            // 54,840,463
    pending: number;
    processingId: string | null;
    error: string | null;
    backend: 'wasm' | 'webgpu' | null;
    modelCached: boolean;
    indexedCount: number;
  };
  enable(options?: { preferWebGPU?: boolean }): Promise<void>;
  disable(): Promise<void>;
  setAutoAnalyze(value: boolean): Promise<void>;
  enqueue(photos: readonly PhotoRecord[]): Promise<void>;
  retry(): Promise<void>;
  search(query: string, photos: readonly PhotoRecord[]): Promise<{ id: string; score: number }[]>;
}
```

Enabling is the explicit model download consent. Auto-organizing future imports is a separate default-off setting. After import, call `enqueue(imported)` only when both `enabled` and `autoAnalyze` are true. The explicit “organize existing” button may enqueue while autoAnalyze is off. Queue capacity is 1,000 items.

Disabling stops the local worker, clears pending work, and switches autoAnalyze off. It preserves downloaded public model files, existing tag suggestions, and local vectors. Re-enabling can reuse them.

Visual search embeds the query locally and ranks only supplied photos with a matching saved vector/content hash. It returns up to 100 results with cosine score at least 0.20. These scores and tag selection thresholds are heuristics, not calibrated confidence probabilities. The small model's quality needs evaluation on real cat pictures and the user's search vocabulary. Metadata search should remain available regardless of AI status.

Vectors are normalized 512-dimensional arrays saved under revision-specific keys in the existing IndexedDB settings store. Old/deleted-photo vectors are filtered out of search; compaction/garbage collection is a future maintenance task.

## Verification and next acceptance checks

Implemented tests cover vector normalization, malformed outputs, cosine ordering, non-cat rejection, tag limits, exact download budget, CDN allowlisting, no credential/body forwarding, and retired routes that never access service bindings.

The deployed CDN was checked for public capabilities, a successful pinned model config download, and model/runtime HEAD responses. Full runtime loader and WASM downloads through the deployed CDN were also verified against the installed package: 53,057 bytes / SHA-256 `0966b6105cd936744498aa60df7a22cbd47af3374dbc64a9ab561c08a71e3611` and 26,861,777 bytes / SHA-256 `49871f5a4409519797e127440868a6d1923339d9185907f301a5b2a1d90af082`, respectively. Public asset integrity does not establish successful browser inference.

Before treating local intelligence as production-ready:

1. In current Chrome Android, enable AI on a fresh installation and observe the exact public downloads. Assert that importing/analyzing/searching never sends preview bytes or search text to any server.
2. Analyze real local photos and a video poster. Confirm suggested tags are visibly reviewable and manual tags/cat assignments remain unchanged.
3. Close/reopen after caching, enable airplane mode, and run both image and text inference. Check that the PWA shell and dedicated worker module are cached as well as the model/runtime.
4. Interrupt download and indexing, reopen, then retry. Test memory pressure, browser storage eviction, denied storage, and a low-memory phone. Measure time and peak memory.
5. Compare retrieval/tag quality against a small annotated real-photo set. Tune thresholds only using evidence; never add an identity claim.

## Native Android continuation

The reusable assets are the pinned ONNX model, its exact tokenizer/configuration files, normalization/ranking rules, user-confirmed metadata, and export format. The browser Web Worker and IndexedDB implementation are PWA-specific and should not be copied as the native execution architecture.

A native implementation should run the same combined CLIP model with ONNX Runtime for Android or a verified converted mobile model, match the tokenizer/image preprocessing exactly, keep vectors and metadata in local application storage, and request consent for public model downloads. Confirm Android runtime compatibility with this quantized ONNX graph before promising GPU/NNAPI acceleration. Native background work, Photo Picker permissions, scoped storage, file exports, memory limits, and lifecycle cancellation require dedicated implementation and tests.

No Kotlin project, APK, Play Store release, native inference benchmark, or native background indexing is included in this checkpoint.

## Primary implementation references

- [Transformers.js introduction and browser runtimes](https://huggingface.co/docs/transformers.js/en/index)
- [Custom model usage / CLIP model API](https://huggingface.co/docs/transformers.js/en/api/models)
- [Environment, model origin, and cache controls](https://huggingface.co/docs/transformers.js/en/api/env)
- [WebGPU guide](https://huggingface.co/docs/transformers.js/guides/webgpu)
- [Pinned TinyCLIP model repository and artifacts](https://huggingface.co/onnx-community/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M-ONNX/tree/9463a9c508a344c837ffefe9d724f3827bf2dc79)
- [Transformers.js official source and releases](https://github.com/huggingface/transformers.js/releases)

