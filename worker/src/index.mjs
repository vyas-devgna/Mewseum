// Public immutable model CDN only. No AI, database, storage, or user-data bindings.
export const MODEL_ID = 'onnx-community/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M-ONNX';
export const MODEL_REVISION = '9463a9c508a344c837ffefe9d724f3827bf2dc79';
export const ASSETS = Object.freeze({
  'config.json': 850,
  'preprocessor_config.json': 468,
  'tokenizer_config.json': 726,
  'tokenizer.json': 3642073,
  'special_tokens_map.json': 133,
  'vocab.json': 862328,
  'merges.txt': 524619,
  'onnx/model_quantized.onnx': 24281512,
});
export const MODEL_PREFIX = '/models/' + MODEL_ID + '/resolve/' + MODEL_REVISION + '/';
export const RUNTIME_VERSION = '1.31.0-dev.20260914-8d85527a0';
export const RUNTIME_PREFIX = '/runtime/onnxruntime-web/' + RUNTIME_VERSION + '/';
export const RUNTIME_ASSETS = Object.freeze({
  'ort-wasm-simd-threaded.asyncify.mjs': 53057,
  'ort-wasm-simd-threaded.asyncify.wasm': 26861777,
});
const CORS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, HEAD, OPTIONS',
  'Access-Control-Allow-Headers': 'Range',
  'Access-Control-Expose-Headers': 'Content-Length, ETag, Content-Type, X-Mewseum-Cache',
  'Cross-Origin-Resource-Policy': 'cross-origin',
  'X-Content-Type-Options': 'nosniff',
};
function json(value, status = 200) {
  return new Response(JSON.stringify(value), { status, headers: { ...CORS, 'Content-Type': 'application/json', 'Cache-Control': 'no-store' } });
}
export default {
  async fetch(request, _env, ctx) {
    const url = new URL(request.url);
    // Retired routes never read a request body or invoke any service.
    if (url.pathname.startsWith('/v1/') && !['/v1/health', '/v1/capabilities'].includes(url.pathname)) {
      return json({ error: 'cloud_processing_disabled', message: 'Mewseum intelligence runs on your device. Cloud analysis, vaults, and metadata sync are disabled.' }, 410);
    }
    if (!['GET', 'HEAD', 'OPTIONS'].includes(request.method)) return json({ error: 'method_not_allowed' }, 405);
    if (request.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
    if (url.search) return json({ error: 'query_parameters_not_supported' }, 400);
    if (request.headers.has('Authorization')) return json({ error: 'credentials_not_supported' }, 400);
    if (url.pathname === '/v1/health' || url.pathname === '/health') {
      return json({ ok: true, service: 'mewseum-public-model-cdn', mode: 'public-assets-only' });
    }
    if (url.pathname === '/v1/capabilities' || url.pathname === '/capabilities') {
      return json({
        imageAnalysis: false, metadataSync: false, metadataSearch: false,
        originalBackup: false, videoOriginalBackup: false, identityRecognition: false,
        semanticSearch: false, cloudInference: false, userDataStorage: false,
        publicModelAssets: true,
        model: { id: MODEL_ID, revision: MODEL_REVISION, dtype: 'q8', weightsBytes: ASSETS['onnx/model_quantized.onnx'] },
      });
    }
    const isRuntime = url.pathname.startsWith(RUNTIME_PREFIX);
    const prefix = isRuntime ? RUNTIME_PREFIX : MODEL_PREFIX;
    const assets = isRuntime ? RUNTIME_ASSETS : ASSETS;
    if (!url.pathname.startsWith(prefix)) return json({ error: 'not_found' }, 404);
    const file = url.pathname.slice(prefix.length);
    if (!Object.hasOwn(assets, file)) return json({ error: 'asset_not_allowed' }, 404);
    const assetHeaders = {
      ...CORS,
      'Content-Type': file.endsWith('.json') ? 'application/json' : file.endsWith('.mjs') ? 'application/javascript' : file.endsWith('.wasm') ? 'application/wasm' : file.endsWith('.txt') ? 'text/plain; charset=utf-8' : 'application/octet-stream',
      'Content-Length': String(assets[file]),
      'Cache-Control': 'public, max-age=31536000, immutable',
      'ETag': '"' + MODEL_REVISION + '-' + file.replaceAll('/', '-') + '"',
    };
    // Full immutable assets are small enough for the browser cache; no private Range forwarding.
    if (request.method === 'HEAD') return new Response(null, { headers: assetHeaders });
    const key = new Request(url.origin + prefix + file);
    const cache = globalThis.caches?.default;
    const cached = await cache?.match(key);
    if (cached) {
      const headers = new Headers(assetHeaders);
      headers.set('X-Mewseum-Cache', 'HIT');
      return new Response(cached.body, { status: cached.status, headers });
    }
    let upstream;
    try {
      // Only this fixed public repository + immutable revision + enumerated files can be fetched.
      // Do not forward any client headers, cookies, query strings, or request bodies.
      const upstreamUrl = isRuntime
        ? 'https://cdn.jsdelivr.net/npm/onnxruntime-web@' + RUNTIME_VERSION + '/dist/' + file
        : 'https://huggingface.co/' + MODEL_ID + '/resolve/' + MODEL_REVISION + '/' + file;
      upstream = await fetch(upstreamUrl, {
        method: 'GET', headers: { 'Accept-Encoding': 'identity' }, redirect: 'follow', signal: AbortSignal.timeout(60_000),
      });
    } catch {
      return json({ error: 'model_download_unavailable', message: 'Model download is temporarily unavailable. Try again when connected.' }, 502);
    }
    if (!upstream.ok || !upstream.body) return json({ error: 'model_download_unavailable' }, 502);
    const length = Number(upstream.headers.get('Content-Length'));
    if (length > 0 && length !== assets[file]) {
      await upstream.body.cancel();
      return json({ error: 'asset_size_mismatch' }, 502);
    }
    const response = new Response(upstream.body, { headers: { ...assetHeaders, 'X-Mewseum-Cache': 'MISS' } });
    if (cache && ctx?.waitUntil) ctx.waitUntil(cache.put(key, response.clone()).catch(() => {}));
    return response;
  },
};

