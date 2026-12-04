import { useEffect, useSyncExternalStore } from 'react';
import { getDatabase, getPreference, setPreference, LIBRARY_CHANGE_EVENT } from './lib/db';
import { applyAnalysis, loadLibrary } from './lib/library';
import type { PhotoRecord } from './types';
import {
  LOCAL_MODEL_ASSETS, LOCAL_MODEL_CACHE, LOCAL_MODEL_ID, LOCAL_MODEL_INFO, LOCAL_MODEL_REVISION,
  cosineScore, normalizeVector, type LocalBackend, type LocalProgress, type LocalWorkerMessage, type LocalWorkerResult,
} from './local-ai.shared';

export { LOCAL_MODEL_INFO } from './local-ai.shared';
export interface LocalAIStatus extends LocalProgress {
  phase: 'disabled' | 'loading' | 'ready' | 'processing' | 'paused' | 'error';
  pending: number;
  processingId: string | null;
  error: string | null;
  backend: LocalBackend | null;
  modelCached: boolean;
  indexedCount: number;
}
export interface LocalSearchResult { id: string; score: number }
interface LocalSettings { version: 1; enabled: boolean; autoAnalyze: boolean; queue: string[]; pausedError?: string }
interface StoredEmbedding { id: string; hash: string; revision: string; vector: number[] }
interface LocalSnapshot { enabled: boolean; autoAnalyze: boolean; status: LocalAIStatus }
export interface LocalIntelligence extends LocalSnapshot {
  /** Explicit consent to download public model files and process previews on this device. */
  enable(options?: { preferWebGPU?: boolean }): Promise<void>;
  disable(): Promise<void>;
  setAutoAnalyze(value: boolean): Promise<void>;
  /** Explicitly queue existing items; callers gate new imports on autoAnalyze. */
  enqueue(photos: readonly PhotoRecord[]): Promise<void>;
  retry(): Promise<void>;
  search(query: string, photos: readonly PhotoRecord[]): Promise<LocalSearchResult[]>;
}
const PREF = 'mewseum:local-intelligence:v1';
const EMBEDDING_PREFIX = 'mewseum:local-embedding:' + LOCAL_MODEL_REVISION + ':';
const MAX_PENDING = 1000;
let settings: LocalSettings = { version: 1, enabled: false, autoAnalyze: false, queue: [] };
let snapshot: LocalSnapshot = { enabled: false, autoAnalyze: false, status: {
  phase: 'disabled', progress: null, downloadedBytes: 0, totalBytes: LOCAL_MODEL_INFO.downloadBytes,
  pending: 0, processingId: null, error: null, backend: null, modelCached: false, indexedCount: 0,
} };
const listeners = new Set<() => void>();
let worker: Worker | undefined;
let requestNumber = 0;
let generation = 0;
let active = 0;
let running = false;
let modelReady = false;
let hydration: Promise<void> | undefined;
let modelLoading: Promise<void> | undefined;
let preferWebGPU = false;
const awaiting = new Map<number, { resolve(value: LocalWorkerResult): void; reject(error: Error): void; timer: ReturnType<typeof setTimeout> }>();
function publish(status: Partial<LocalAIStatus> = {}) {
  snapshot = {
    enabled: settings.enabled, autoAnalyze: settings.autoAnalyze,
    status: { ...snapshot.status, ...status, pending: settings.queue.length },
  };
  for (const listener of listeners) listener();
}
function message(error: unknown) {
  return error instanceof Error ? error.message : 'On-device intelligence could not finish. Tap Retry when you are ready.';
}
function stopWorker(reason = 'On-device intelligence was paused.') {
  generation++;
  worker?.terminate(); worker = undefined; modelReady = false; modelLoading = undefined;
  for (const pending of awaiting.values()) { clearTimeout(pending.timer); pending.reject(new Error(reason)); }
  awaiting.clear();
}
function fail(error: unknown) {
  settings.pausedError = message(error);
  stopWorker();
  publish({ phase: navigator.onLine === false ? 'paused' : 'error', error: settings.pausedError, processingId: null });
  void save().catch(() => {});
}
async function save() {
  await setPreference(PREF, { ...settings, queue: [...settings.queue] });
}
async function cachePresent() {
  if (typeof caches === 'undefined') return false;
  try {
    if (!(await caches.has(LOCAL_MODEL_CACHE))) return false;
    const cache = await caches.open(LOCAL_MODEL_CACHE);
    for (const asset of LOCAL_MODEL_ASSETS) {
      const result = await cache.match(asset.url);
      if (!result || Number(result.headers.get('Content-Length')) !== asset.bytes) return false;
    }
    return true;
  } catch { return false; }
}
async function embeddings(): Promise<StoredEmbedding[]> {
  const db = await getDatabase();
  const records = await db.getAll('settings', IDBKeyRange.bound(EMBEDDING_PREFIX, EMBEDDING_PREFIX + '\uffff'));
  return records.map(record => record.value as StoredEmbedding)
    .filter(record => record?.revision === LOCAL_MODEL_REVISION && typeof record.id === 'string' && Array.isArray(record.vector) && record.vector.length === 512);
}
async function refreshCount() {
  const [stored, library] = await Promise.all([embeddings(), loadLibrary()]);
  const hashes = new Map(library.photos.map(photo => [photo.id, photo.hash]));
  publish({ indexedCount: stored.filter(item => hashes.get(item.id) === item.hash).length });
}
async function hydrate() {
  hydration ??= (async () => {
    const saved = await getPreference<LocalSettings>(PREF);
    if (saved?.version === 1) {
      settings = { version: 1, enabled: saved.enabled === true, autoAnalyze: saved.autoAnalyze === true,
        queue: Array.isArray(saved.queue) ? [...new Set(saved.queue.filter(id => typeof id === 'string'))].slice(0, MAX_PENDING) : [],
        pausedError: typeof saved.pausedError === 'string' ? saved.pausedError.slice(0, 1000) : undefined };
    }
    publish({ phase: settings.enabled ? (settings.pausedError ? 'error' : 'paused') : 'disabled',
      error: settings.enabled ? settings.pausedError ?? null : null, modelCached: await cachePresent() });
    await refreshCount();
  })();
  return hydration;
}
function createWorker() {
  if (worker) return worker;
  worker = new Worker(new URL('./local-ai.worker.ts', import.meta.url), { type: 'module', name: 'mewseum-local-intelligence' });
  worker.onmessage = event => {
    const data = event.data as LocalProgress & { type: string; id?: number; error?: string; result?: LocalWorkerResult };
    if (data.type === 'progress') {
      publish({ progress: data.progress, downloadedBytes: data.downloadedBytes, totalBytes: data.totalBytes });
      return;
    }
    const pending = awaiting.get(data.id ?? -1);
    if (!pending) return;
    awaiting.delete(data.id!); clearTimeout(pending.timer);
    if (data.type === 'error') pending.reject(new Error(data.error || 'The local model could not finish.'));
    else pending.resolve(data.result || {});
  };
  worker.onerror = event => {
    event.preventDefault();
    fail(new Error('The local model could not start on this browser. Try current Chrome, or continue using tags and albums.'));
  };
  return worker;
}
function request(type: LocalWorkerMessage['type'], detail: Omit<LocalWorkerMessage, 'id' | 'type'> = {}) {
  const current = createWorker();
  const id = ++requestNumber;
  return new Promise<LocalWorkerResult>((resolve, reject) => {
    const timer = setTimeout(() => {
      awaiting.delete(id);
      reject(new Error(type === 'init' ? 'Model setup took too long. Tap Retry to resume saved downloads.' : 'This device took too long to analyze the preview. Tap Retry when ready.'));
    }, type === 'init' ? 300_000 : 90_000);
    awaiting.set(id, { resolve, reject, timer });
    current.postMessage({ id, type, ...detail } satisfies LocalWorkerMessage);
  });
}
async function ensureModel() {
  if (!settings.enabled) throw new Error('Enable on-device intelligence first.');
  if (modelReady) return;
  if (modelLoading) return modelLoading;
  const started = generation;
  publish({ phase: 'loading', error: null, progress: 0, downloadedBytes: 0 });
  const currentLoad = (async () => {
    const result = await request('init', { preferWebGPU });
    if (!settings.enabled || generation !== started) return;
    modelReady = true;
    publish({ phase: 'ready', progress: 100, downloadedBytes: LOCAL_MODEL_INFO.downloadBytes,
      backend: result.backend ?? 'wasm', modelCached: result.modelCached === true, error: null });
  })();
  modelLoading = currentLoad;
  try { await currentLoad; }
  finally { if (modelLoading === currentLoad) modelLoading = undefined; }
}
async function drain() {
  const started = generation;
  while (settings.enabled && active > 0 && settings.queue.length && generation === started) {
    const id = settings.queue[0];
    const photo = await (await getDatabase()).get('photos', id);
    if (!photo) {
      settings.queue = settings.queue.filter(value => value !== id); await save(); publish(); continue;
    }
    const existing = await getPreference<StoredEmbedding>(EMBEDDING_PREFIX + id);
    if (existing?.hash === photo.hash && existing.revision === LOCAL_MODEL_REVISION) {
      settings.queue = settings.queue.filter(value => value !== id); await save(); publish(); continue;
    }
    publish({ phase: 'processing', processingId: id, error: null });
    // Only the prebuilt image preview (one poster frame for video) crosses into our local worker.
    const result = await request('image', { preview: photo.preview });
    if (!settings.enabled || generation !== started) return;
    const current = await (await getDatabase()).get('photos', id);
    if (current?.hash === photo.hash && result.vector) {
      const vector = normalizeVector(result.vector);
      await setPreference<StoredEmbedding>(EMBEDDING_PREFIX + id, { id, hash: photo.hash, revision: LOCAL_MODEL_REVISION, vector });
      await applyAnalysis(id, { tags: result.tags ?? [], model: LOCAL_MODEL_ID, version: LOCAL_MODEL_REVISION, source: 'device' });
      publish({ indexedCount: snapshot.status.indexedCount + 1 });
    }
    settings.queue = settings.queue.filter(value => value !== id);
    await save(); publish();
  }
  if (settings.enabled && generation === started) publish({ phase: 'ready', processingId: null });
}
async function pump() {
  if (running || !active || !settings.enabled || snapshot.status.error || !settings.queue.length) return;
  running = true;
  const started = generation;
  try {
    await ensureModel();
    if (!settings.enabled || !active) return;
    if (navigator.locks) {
      await navigator.locks.request('mewseum-local-intelligence', { ifAvailable: true }, async lock => {
        if (!lock) { publish({ phase: 'paused', error: 'Another Mewseum tab is organizing. Close it, then tap Retry.' }); return; }
        await drain();
      });
    } else await drain();
  } catch (error) {
    if (settings.enabled && generation === started) fail(error);
  } finally { running = false; }
}
async function enable(options: { preferWebGPU?: boolean } = {}) {
  await hydrate();
  preferWebGPU = options.preferWebGPU === true;
  settings.enabled = true;
  settings.pausedError = undefined;
  await save(); publish({ error: null });
  try { await ensureModel(); void pump(); }
  catch (error) { if (settings.enabled) fail(error); throw error; }
}
async function disable() {
  await hydrate();
  settings.enabled = false; settings.autoAnalyze = false; settings.queue = []; settings.pausedError = undefined;
  stopWorker('On-device intelligence is turned off.');
  await save();
  publish({ phase: 'disabled', error: null, processingId: null, backend: null, progress: null });
}
async function setAutoAnalyze(value: boolean) {
  await hydrate();
  if (value && !settings.enabled) throw new Error('Enable on-device intelligence before organizing new imports automatically.');
  settings.autoAnalyze = value;
  await save(); publish();
}
async function enqueue(photos: readonly PhotoRecord[]) {
  await hydrate();
  if (!settings.enabled) throw new Error('Enable on-device intelligence before organizing pictures.');
  const ids = [...new Set([...settings.queue, ...photos.map(photo => photo.id)])];
  if (ids.length > MAX_PENDING) throw new Error('Organize up to 1,000 items at a time. Let this queue finish first.');
  settings.queue = ids;
  await save(); publish();
  void pump();
}
async function retry() {
  await hydrate();
  if (!settings.enabled) throw new Error('Enable on-device intelligence first.');
  stopWorker();
  settings.pausedError = undefined;
  await save();
  publish({ error: null, processingId: null });
  try { await ensureModel(); void pump(); }
  catch (error) { if (settings.enabled) fail(error); throw error; }
}
async function search(query: string, photos: readonly PhotoRecord[]): Promise<LocalSearchResult[]> {
  await hydrate();
  if (!settings.enabled) throw new Error('Enable on-device intelligence to use visual search.');
  if (!query.trim()) return [];
  if (snapshot.status.error) throw new Error(snapshot.status.error);
  const stored = await embeddings();
  const hashes = new Map(photos.map(photo => [photo.id, photo.hash]));
  const relevant = stored.filter(item => hashes.get(item.id) === item.hash);
  if (!relevant.length) return [];
  try {
    await ensureModel();
    const started = generation;
    const result = await request('text', { query: query.trim().slice(0, 300) });
    if (!settings.enabled || generation !== started || !result.vector) return [];
    const vector = normalizeVector(result.vector);
    return relevant.map(item => ({ id: item.id, score: cosineScore(vector, item.vector) }))
      .filter(item => item.score >= 0.20).sort((a, b) => b.score - a.score).slice(0, 100);
  } catch (error) { if (settings.enabled) fail(error); throw error; }
}
function libraryChanged() { void refreshCount().catch(() => {}); }
function start() {
  active++;
  if (active === 1) window.addEventListener(LIBRARY_CHANGE_EVENT, libraryChanged);
  void hydrate().then(async () => {
    if (!active || !settings.enabled || settings.pausedError) return;
    try { await ensureModel(); void pump(); } catch (error) { if (settings.enabled && active) fail(error); }
  }).catch(error => publish({ phase: 'error', error: message(error) }));
  return () => {
    active = Math.max(0, active - 1);
    if (!active) {
      window.removeEventListener(LIBRARY_CHANGE_EVENT, libraryChanged);
      queueMicrotask(() => { if (!active) stopWorker('Open Mewseum to continue organizing.'); });
    }
  };
}
const subscribe = (listener: () => void) => { listeners.add(listener); return () => { listeners.delete(listener); }; };
const getSnapshot = () => snapshot;
export function useLocalIntelligence(): LocalIntelligence {
  const current = useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
  useEffect(start, []);
  return { ...current, enable, disable, setAutoAnalyze, enqueue, retry, search };
}

