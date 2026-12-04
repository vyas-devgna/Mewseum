export const LOCAL_MODEL_ID = 'onnx-community/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M-ONNX';
export const LOCAL_MODEL_REVISION = '9463a9c508a344c837ffefe9d724f3827bf2dc79';
export const LOCAL_RUNTIME_VERSION = '1.31.0-dev.20260914-8d85527a0';
export const LOCAL_MODEL_CDN = 'https://mewseum-api.vyasdevgna.workers.dev';
export const LOCAL_MODEL_BASE = LOCAL_MODEL_CDN + '/models/' + LOCAL_MODEL_ID + '/resolve/' + LOCAL_MODEL_REVISION + '/';
export const LOCAL_RUNTIME_BASE = LOCAL_MODEL_CDN + '/runtime/onnxruntime-web/' + LOCAL_RUNTIME_VERSION + '/';
export const LOCAL_MODEL_CACHE = 'mewseum-local-ai-' + LOCAL_MODEL_REVISION + '-' + LOCAL_RUNTIME_VERSION;
export const LOCAL_MODEL_ASSETS = [
  { url: LOCAL_MODEL_BASE + 'config.json', bytes: 850 },
  { url: LOCAL_MODEL_BASE + 'preprocessor_config.json', bytes: 468 },
  { url: LOCAL_MODEL_BASE + 'tokenizer_config.json', bytes: 726 },
  { url: LOCAL_MODEL_BASE + 'tokenizer.json', bytes: 3642073 },
  { url: LOCAL_MODEL_BASE + 'onnx/model_quantized.onnx', bytes: 24281512,
    sha256: '10921310ddef06557ec1598d1260470a0a4db53f70ffe0deb60b946dcad6d27a' },
  { url: LOCAL_RUNTIME_BASE + 'ort-wasm-simd-threaded.asyncify.mjs', bytes: 53057,
    sha256: '0966b6105cd936744498aa60df7a22cbd47af3374dbc64a9ab561c08a71e3611' },
  { url: LOCAL_RUNTIME_BASE + 'ort-wasm-simd-threaded.asyncify.wasm', bytes: 26861777,
    sha256: '49871f5a4409519797e127440868a6d1923339d9185907f301a5b2a1d90af082' },
] as const;
export const LOCAL_MODEL_INFO = {
  name: 'TinyCLIP', id: LOCAL_MODEL_ID, revision: LOCAL_MODEL_REVISION,
  weightsBytes: 24281512, downloadBytes: LOCAL_MODEL_ASSETS.reduce((sum, asset) => sum + asset.bytes, 0),
  embeddingDimensions: 512, source: 'device' as const,
};
export const CAT_PROMPTS = [
  { tag: 'sleepy', text: 'a photo of a cat sleeping with its eyes closed' },
  { tag: 'playtime', text: 'a photo of a cat playing with a toy' },
  { tag: 'box lover', text: 'a photo of a cat sitting inside a cardboard box' },
  { tag: 'window watcher', text: 'a photo of a cat looking out of a window' },
  { tag: 'sunbeam', text: 'a photo of a cat lying in a bright sunbeam' },
  { tag: 'curled up', text: 'a photo of a cat curled up in a ball' },
  { tag: 'belly up', text: 'a photo of a cat lying on its back with its belly up' },
  { tag: 'close up', text: 'a close up portrait photograph of a cat face' },
  { tag: 'tongue out', text: 'a photo of a cat sticking its tongue out' },
  { tag: 'yawning', text: 'a photo of a cat yawning with its mouth wide open' },
  { tag: 'stretching', text: 'a photo of a cat stretching its legs' },
  { tag: 'cuddles', text: 'a photo of two cats cuddling together' },
  { tag: 'tiny kitten', text: 'a photo of a tiny young kitten' },
  { tag: 'outdoors', text: 'a photo of a cat outdoors in a garden' },
  { tag: 'cozy blanket', text: 'a photo of a cat resting on a soft blanket' },
  { tag: 'loaf', text: 'a photo of a cat sitting with its paws tucked underneath' },
  { tag: 'orange cat', text: 'a photo of an orange ginger cat' },
  { tag: 'black cat', text: 'a photo of a black cat' },
  { tag: 'white cat', text: 'a photo of a white cat' },
  { tag: 'tabby', text: 'a photo of a striped tabby cat' },
  { tag: null, text: 'a photograph of a dog' },
  { tag: null, text: 'a photograph of a landscape with no animals' },
  { tag: null, text: 'a photograph of a person with no animals' },
  { tag: null, text: 'a screenshot of text and documents' },
] as const;
export function normalizeVector(input: ArrayLike<number>): number[] {
  const values = Array.from(input);
  if (values.length !== 512 || values.some(value => !Number.isFinite(value))) throw new Error('The local model returned an invalid embedding.');
  const norm = Math.sqrt(values.reduce((sum, value) => sum + value * value, 0));
  if (norm < 1e-12) throw new Error('The local model returned an empty embedding.');
  return values.map(value => value / norm);
}
export function cosineScore(a: ArrayLike<number>, b: ArrayLike<number>): number {
  if (a.length !== b.length) return -1;
  let sum = 0;
  for (let index = 0; index < a.length; index++) sum += a[index] * b[index];
  return Number.isFinite(sum) ? Math.max(-1, Math.min(1, sum)) : -1;
}
export function chooseSuggestions(image: number[], prompts: number[][]): string[] {
  const ranked = CAT_PROMPTS.map((prompt, index) => ({ ...prompt, score: cosineScore(image, prompts[index] ?? []) }))
    .sort((a, b) => b.score - a.score);
  const first = ranked[0];
  // Conservative heuristic, not a calibrated probability. Users confirm every suggestion.
  if (!first?.tag || first.score < 0.23) return [];
  const nonCat = Math.max(...ranked.filter(item => !item.tag).map(item => item.score));
  return ranked.filter(item => item.tag && item.score >= Math.max(0.23, first.score - 0.025, nonCat + 0.025))
    .slice(0, 3).map(item => item.tag as string);
}
export interface LocalProgress { progress: number | null; downloadedBytes: number; totalBytes: number }
export type LocalBackend = 'wasm' | 'webgpu';
export interface LocalWorkerResult {
  backend?: LocalBackend; modelCached?: boolean; vector?: number[]; tags?: string[];
}
export interface LocalWorkerMessage {
  id: number; type: 'init' | 'image' | 'text'; preview?: Blob; query?: string; preferWebGPU?: boolean;
}

