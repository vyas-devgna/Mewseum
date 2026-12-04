/// <reference lib="webworker" />
import { AutoTokenizer, AutoProcessor, CLIPModel, RawImage, env } from '@huggingface/transformers';
import {
  CAT_PROMPTS, LOCAL_MODEL_ASSETS, LOCAL_MODEL_BASE, LOCAL_MODEL_CACHE, LOCAL_MODEL_CDN,
  LOCAL_MODEL_ID, LOCAL_MODEL_INFO, LOCAL_MODEL_REVISION, LOCAL_RUNTIME_BASE,
  chooseSuggestions, normalizeVector, type LocalBackend, type LocalWorkerMessage,
} from './local-ai.shared';

const scope = self as DedicatedWorkerGlobalScope;
let tokenizer: Awaited<ReturnType<typeof AutoTokenizer.from_pretrained>>;
let processor: Awaited<ReturnType<typeof AutoProcessor.from_pretrained>>;
let model: Awaited<ReturnType<typeof CLIPModel.from_pretrained>>;
let backend: LocalBackend = 'wasm';
let ready = false;
let promptVectors: number[][] = [];
let dummyPixels: Record<string, unknown>;
let neutralTokens: Record<string, unknown>;
const allowedUrls = new Set<string>(LOCAL_MODEL_ASSETS.map(asset => asset.url));
const nativeFetch = globalThis.fetch.bind(globalThis);

function report(done: number) {
  scope.postMessage({ type: 'progress', progress: Math.min(100, 100 * done / LOCAL_MODEL_INFO.downloadBytes),
    downloadedBytes: done, totalBytes: LOCAL_MODEL_INFO.downloadBytes });
}
async function prepareAssets() {
  if (!('caches' in scope)) throw new Error('Model storage is unavailable. Open Mewseum in a normal Chrome tab with storage enabled.');
  const cache = await caches.open(LOCAL_MODEL_CACHE);
  let done = 0;
  for (const asset of LOCAL_MODEL_ASSETS) {
    const cached = await cache.match(asset.url);
    if (cached && Number(cached.headers.get('Content-Length')) === asset.bytes) {
      done += asset.bytes; report(done); continue;
    }
    if (scope.navigator.onLine === false) throw new Error('The model is not fully saved on this device. Go online, then tap Retry to finish the download.');
    const response = await nativeFetch(asset.url, {
      method: 'GET', credentials: 'omit', referrerPolicy: 'no-referrer',
      signal: AbortSignal.timeout(180_000),
    });
    if (!response.ok || !response.body) throw new Error('The model download could not finish. Check your connection and tap Retry.');
    const reader = response.body.getReader();
    const parts: Uint8Array[] = [];
    let loaded = 0;
    while (true) {
      const part = await reader.read();
      if (part.done) break;
      loaded += part.value.byteLength;
      if (loaded > asset.bytes) { await reader.cancel(); throw new Error('The downloaded model file has an unexpected size.'); }
      parts.push(part.value); report(done + loaded);
    }
    if (loaded !== asset.bytes) throw new Error('The model download was incomplete. Tap Retry to continue.');
    const data = new Uint8Array(loaded);
    let offset = 0;
    for (const part of parts) { data.set(part, offset); offset += part.byteLength; }
    if ('sha256' in asset) {
      const digest = Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', data)), value => value.toString(16).padStart(2, '0')).join('');
      if (digest !== asset.sha256) throw new Error('The model integrity check failed. Nothing was analyzed; please retry the download.');
    }
    await cache.put(asset.url, new Response(data, { headers: {
      'Content-Length': String(loaded), 'Content-Type': response.headers.get('Content-Type') || 'application/octet-stream',
    } }));
    done += loaded; report(done);
  }
  return cache;
}
function release(record: Record<string, unknown>) {
  for (const item of Object.values(record)) {
    if (item && typeof item === 'object' && 'dispose' in item && typeof item.dispose === 'function') item.dispose();
  }
}
function vectors(tensor: { data: ArrayLike<number>; dims: number[] }): number[][] {
  if (tensor.dims.length !== 2 || tensor.dims[1] !== 512) throw new Error('The local model returned an unexpected embedding shape.');
  const data = Array.from(tensor.data);
  return Array.from({ length: tensor.dims[0] }, (_, index) => normalizeVector(data.slice(index * 512, (index + 1) * 512)));
}
async function initialize(preferWebGPU = false) {
  if (ready) return { backend, modelCached: true };
  const cache = await prepareAssets();
  env.allowLocalModels = false;
  // Only cached immutable public assets are accessible to Transformers.js.
  // Inference and user input never have a network route.
  env.allowRemoteModels = false;
  env.remoteHost = LOCAL_MODEL_CDN + '/models/';
  env.remotePathTemplate = '{model}/resolve/{revision}/';
  env.useBrowserCache = true;
  env.useFSCache = false;
  env.useWasmCache = true;
  env.cacheKey = LOCAL_MODEL_CACHE;
  env.fetch = async (input: string | URL) => {
    const url = String(input);
    if (!allowedUrls.has(url)) return new Response(null, { status: 404 });
    const saved = await cache.match(url);
    if (!saved) throw new Error('A local model file was cleared. Go online and tap Retry.');
    return saved;
  };
  const wasm = env.backends.onnx.wasm;
  if (wasm) {
    wasm.numThreads = 1; // Works without cross-origin isolation on GitHub Pages / Android.
    wasm.proxy = false; // This entire module already runs in its own dedicated worker.
    wasm.wasmPaths = {
      mjs: LOCAL_RUNTIME_BASE + 'ort-wasm-simd-threaded.asyncify.mjs',
      wasm: LOCAL_RUNTIME_BASE + 'ort-wasm-simd-threaded.asyncify.wasm',
    };
  }
  const options = { revision: LOCAL_MODEL_REVISION, local_files_only: true };
  tokenizer = await AutoTokenizer.from_pretrained(LOCAL_MODEL_ID, options);
  processor = await AutoProcessor.from_pretrained(LOCAL_MODEL_ID, options);
  const gpuAvailable = 'gpu' in scope.navigator;
  backend = preferWebGPU && gpuAvailable ? 'webgpu' : 'wasm';
  try {
    model = await CLIPModel.from_pretrained(LOCAL_MODEL_ID, { ...options, dtype: 'q8', device: backend });
  } catch (error) {
    if (backend !== 'webgpu') throw error;
    backend = 'wasm';
    model = await CLIPModel.from_pretrained(LOCAL_MODEL_ID, { ...options, dtype: 'q8', device: 'wasm' });
  }
  const blank = new RawImage(new Uint8ClampedArray(224 * 224 * 3).fill(128), 224, 224, 3);
  dummyPixels = await processor(blank);
  neutralTokens = tokenizer('a photo of a cat', { padding: true, truncation: true });
  const tokens = tokenizer(CAT_PROMPTS.map(prompt => prompt.text), { padding: true, truncation: true });
  const output = await model({ ...tokens, ...dummyPixels });
  promptVectors = vectors(output.text_embeds);
  release(output); release(tokens);
  ready = true;
  return { backend, modelCached: true };
}
async function analyze(preview: Blob) {
  if (!ready) throw new Error('Enable on-device intelligence before analyzing pictures.');
  if (!(preview instanceof Blob) || !preview.type.startsWith('image/') || preview.size > 4 * 1024 * 1024) {
    throw new Error('A supported preview image is required. Videos use one poster frame.');
  }
  const image = await RawImage.fromBlob(preview);
  const pixels = await processor(image);
  const output = await model({ ...neutralTokens, ...pixels });
  const vector = vectors(output.image_embeds)[0];
  const tags = chooseSuggestions(vector, promptVectors);
  release(output); release(pixels);
  return { vector, tags, backend };
}
async function embedText(query: string) {
  if (!ready) throw new Error('Enable on-device intelligence before visual search.');
  const text = query.trim().slice(0, 300);
  if (!text) throw new Error('Type something to look for.');
  const tokens = tokenizer('a photo of ' + text, { padding: true, truncation: true });
  const output = await model({ ...tokens, ...dummyPixels });
  const vector = vectors(output.text_embeds)[0];
  release(output); release(tokens);
  return { vector, backend };
}
let sequence = Promise.resolve();
scope.onmessage = (event: MessageEvent<LocalWorkerMessage>) => {
  const message = event.data;
  sequence = sequence.then(async () => {
    try {
      const result = message.type === 'init' ? await initialize(message.preferWebGPU)
        : message.type === 'image' ? await analyze(message.preview!)
        : message.type === 'text' ? await embedText(message.query || '')
        : (() => { throw new Error('Unknown local model operation.'); })();
      scope.postMessage({ id: message.id, type: 'result', result });
    } catch (error) {
      scope.postMessage({ id: message.id, type: 'error', error: error instanceof Error ? error.message : 'The local model could not complete this operation.' });
    }
  });
};

