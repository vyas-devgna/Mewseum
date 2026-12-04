import { useEffect, useSyncExternalStore } from 'react';
import {
  API_URL, CloudError, analyzePhoto, createVault, getCloudMetadata, getVault,
  recoverVault, syncMetadata,
  type CloudAnalysis, type CloudMetadataSnapshot, type CloudVault,
} from './cloud';
import { getDatabase, LIBRARY_CHANGE_EVENT } from './lib/db';
import { applyAnalysis, loadLibrary } from './lib/library';
import type { LibrarySnapshot, PhotoRecord } from './types';

export interface AutomationOptions {
  autoAnalyzeNewImports: boolean;
  autoSyncMetadata: boolean;
}
export type AutomationPause = 'offline' | 'disabled' | 'rate-limit' | 'retry' | 'conflict' | 'review' | 'vault' | 'another-tab' | null;
export interface AutomationStatus {
  ready: boolean;
  pending: number;
  processing: string | null;
  syncing: boolean;
  syncPending: boolean;
  error: string | null;
  errorCode: string | null;
  paused: AutomationPause;
  retryAt: string | null;
  lastSync: string | null;
  appOpenOnly: true;
}
export interface AutomationSnapshot {
  options: AutomationOptions;
  status: AutomationStatus;
}
export interface AutomationApproval {
  /** Explicit Settings consent to ongoing previews/metadata while the app is open. */
  consent?: boolean;
  /** Revision the user has reviewed and explicitly agreed to replace. Never an automatic retry. */
  reviewedRevision?: number;
}
export class AutomationReviewError extends CloudError {
  readonly remoteRevision: number;
  readonly remoteCounts: { photos: number; cats: number; collections: number };

  constructor(revision: number, snapshot: CloudMetadataSnapshot) {
    super('This vault already has cloud details. Download and review them before allowing this device to replace them automatically.', 'cloud_review_required', 409);
    this.name = 'AutomationReviewError';
    this.remoteRevision = revision;
    this.remoteCounts = { photos: snapshot.photos.length, cats: snapshot.cats.length, collections: snapshot.collections.length };
  }
}
type Scope = 'analysis' | 'sync';
interface Failure {
  code: string;
  message: string;
  pause: Exclude<AutomationPause, 'offline' | 'disabled' | 'another-tab' | null>;
  retryAt?: string;
  photoId?: string;
}
interface StoredAutomation {
  version: 1;
  options: AutomationOptions;
  queue: string[];
  seenPhotoIds: string[];
  vaultId: string | null;
  lastFingerprint: string | null;
  lastSync: string | null;
  failures: Partial<Record<Scope, Failure>>;
}
export interface AutomationController {
  getSnapshot(): AutomationSnapshot;
  subscribe(listener: () => void): () => void;
  /** Mount while the app is open. Cleanup stops scheduling; it cannot retract a preview already sent. */
  start(): () => void;
  setOptions(next: Partial<AutomationOptions>, approval?: AutomationApproval): Promise<AutomationSnapshot>;
  enqueueImported(photos: readonly PhotoRecord[] | readonly string[]): Promise<number>;
  retry(approval?: AutomationApproval): Promise<AutomationSnapshot>;
  /** Local rescan, useful after an explicit cloud connection change. */
  refresh(): Promise<void>;
}
interface AutomationDependencies {
  read(): Promise<unknown>;
  update(change: (stored: StoredAutomation) => StoredAutomation): Promise<StoredAutomation>;
  loadLibrary(): Promise<LibrarySnapshot>;
  getVault(): Promise<CloudVault | undefined>;
  createVault(): Promise<CloudVault>;
  recoverVault(key: string): Promise<CloudVault>;
  getCloudMetadata(expectedVaultId?: string): Promise<{ revision: number; snapshot: CloudMetadataSnapshot; updatedAt: string | null }>;
  syncMetadata(snapshot: LibrarySnapshot, expectedVaultId?: string): Promise<{ revision: number; synced: true; originalsBackedUp: false }>;
  analyzePhoto(photo: PhotoRecord, expectedVaultId?: string): Promise<CloudAnalysis>;
  applyAnalysis(id: string, result: { tags: string[]; description: string; model: string; source: 'cloud' }): Promise<unknown>;
  online(): boolean;
  now(): number;
  listen(notify: () => void): () => void;
  broadcast(): void;
  workLock(work: () => Promise<void>): Promise<boolean>;
  debounceMs: number;
  maxWaitMs: number;
}

const OPTIONS: AutomationOptions = { autoAnalyzeNewImports: false, autoSyncMetadata: false };
const PREF_KEY = 'automation-v1:' + API_URL;
const LEASE_KEY = 'automation-lease-v1:' + API_URL;
const QUEUE_LIMIT = 200;
const emptyStored = (): StoredAutomation => ({
  version: 1, options: { ...OPTIONS }, queue: [], seenPhotoIds: [], vaultId: null,
  lastFingerprint: null, lastSync: null, failures: {},
});
function sanitize(value: unknown): StoredAutomation {
  const data = value && typeof value === 'object' ? value as Partial<StoredAutomation> : {};
  const ids = (input: unknown, limit: number) => Array.isArray(input)
    ? [...new Set(input.filter((id): id is string => typeof id === 'string' && id.length <= 128))].slice(0, limit) : [];
  return {
    version: 1,
    options: { autoAnalyzeNewImports: data.options?.autoAnalyzeNewImports === true, autoSyncMetadata: data.options?.autoSyncMetadata === true },
    queue: ids(data.queue, QUEUE_LIMIT),
    seenPhotoIds: ids(data.seenPhotoIds, Infinity),
    vaultId: typeof data.vaultId === 'string' ? data.vaultId : null,
    lastFingerprint: typeof data.lastFingerprint === 'string' ? data.lastFingerprint : null,
    lastSync: typeof data.lastSync === 'string' ? data.lastSync : null,
    failures: data.failures && typeof data.failures === 'object' ? data.failures : {},
  };
}
async function readStored() {
  return (await (await getDatabase()).get('settings', PREF_KEY))?.value;
}
async function updateStored(change: (current: StoredAutomation) => StoredAutomation) {
  const db = await getDatabase();
  const tx = db.transaction('settings', 'readwrite');
  const next = change(sanitize((await tx.store.get(PREF_KEY))?.value));
  await tx.store.put({ key: PREF_KEY, value: next });
  await tx.done;
  return next;
}
let channel: BroadcastChannel | undefined;
let channelUsers = 0;
function broadcast() { channel?.postMessage({ type: 'changed' }); }
function listen(notify: () => void) {
  const events = [LIBRARY_CHANGE_EVENT, 'online', 'offline', 'focus'];
  events.forEach(event => window.addEventListener(event, notify));
  if (typeof BroadcastChannel !== 'undefined') {
    channel ??= new BroadcastChannel('mewseum-automation:' + API_URL);
    channelUsers++;
    channel.addEventListener('message', notify);
  }
  return () => {
    events.forEach(event => window.removeEventListener(event, notify));
    channel?.removeEventListener('message', notify);
    if (channel && --channelUsers <= 0) { channel.close(); channel = undefined; channelUsers = 0; }
  };
}
async function workLock(work: () => Promise<void>) {
  if (navigator.locks) {
    return navigator.locks.request('mewseum-automation-work:' + API_URL, { ifAvailable: true }, async lock => {
      if (!lock) return false;
      await work();
      return true;
    });
  }
  // Older browsers use an IndexedDB lease. One job is bounded by the cloud
  // client's 90-second timeout; a closed tab's lease expires after two minutes.
  const owner = crypto.randomUUID();
  const db = await getDatabase();
  const tx = db.transaction('settings', 'readwrite');
  const current = (await tx.store.get(LEASE_KEY))?.value as { owner: string; until: number } | undefined;
  if (current && current.until > Date.now()) { await tx.done; return false; }
  await tx.store.put({ key: LEASE_KEY, value: { owner, until: Date.now() + 120_000 } });
  await tx.done;
  try { await work(); return true; }
  finally {
    const release = db.transaction('settings', 'readwrite');
    const held = (await release.store.get(LEASE_KEY))?.value as { owner: string } | undefined;
    if (held?.owner === owner) await release.store.delete(LEASE_KEY);
    await release.done;
  }
}
const defaults: AutomationDependencies = {
  read: readStored, update: updateStored, loadLibrary, getVault, createVault, recoverVault,
  getCloudMetadata: expectedVaultId => getCloudMetadata({ expectedVaultId }),
  syncMetadata: (snapshot, expectedVaultId) => syncMetadata(snapshot, { expectedVaultId }),
  analyzePhoto: (photo, expectedVaultId) => analyzePhoto(photo, { expectedVaultId }),
  applyAnalysis,
  online: () => navigator.onLine,
  now: () => Date.now(),
  listen, broadcast, workLock,
  debounceMs: 4_000,
  maxWaitMs: 30_000,
};
function stable(value: unknown): string {
  if (Array.isArray(value)) return '[' + value.map(stable).join(',') + ']';
  if (value && typeof value === 'object') {
    return '{' + Object.entries(value).filter(([, item]) => item !== undefined)
      .sort(([a], [b]) => a.localeCompare(b)).map(([key, item]) => JSON.stringify(key) + ':' + stable(item)).join(',') + '}';
  }
  return JSON.stringify(value) ?? 'null';
}
/** Ignore processing flags, timestamps, and UI/storage errors; retain actual edits and suggestions. */
export async function automationFingerprint(snapshot: LibrarySnapshot | CloudMetadataSnapshot): Promise<string> {
  const meaningful = {
    photos: snapshot.photos.map(photo => {
      const {
        original: _original, preview: _preview, updatedAt: _updatedAt, analysisStatus: _analysisStatus,
        storageStatus: _storageStatus, cloudId: _cloudId, error: _error, ...rest
      } = photo as PhotoRecord;
      if (rest.analysis) {
        const { analysedAt: _analysedAt, ...observation } = rest.analysis;
        return { ...rest, analysis: observation };
      }
      return rest;
    }).sort((a, b) => a.id.localeCompare(b.id)),
    cats: snapshot.cats.map(({ updatedAt: _updatedAt, ...cat }) => cat).sort((a, b) => a.id.localeCompare(b.id)),
    collections: snapshot.collections.map(({ updatedAt: _updatedAt, ...collection }) => collection).sort((a, b) => a.id.localeCompare(b.id)),
  };
  const hash = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(stable(meaningful)));
  return [...new Uint8Array(hash)].map(value => value.toString(16).padStart(2, '0')).join('');
}
function syncableSnapshot(snapshot: LibrarySnapshot): LibrarySnapshot {
  return {
    ...snapshot,
    photos: snapshot.photos.map(photo => ({
      ...photo,
      analysisStatus: photo.analysis ? 'complete' : 'idle',
      error: undefined,
    })),
  };
}
function isNonempty(snapshot: CloudMetadataSnapshot) {
  return Boolean(snapshot.photos.length || snapshot.cats.length || snapshot.collections.length);
}
function failure(error: unknown, now: number, photoId?: string): Failure {
  const cloud = error instanceof CloudError ? error : null;
  const code = cloud?.code || 'automation_error';
  const pause: Failure['pause'] = code === 'revision_conflict' ? 'conflict'
    : code === 'cloud_review_required' ? 'review'
      : code === 'rate_limited' ? 'rate-limit'
        : ['vault_required', 'vault_changed', 'unauthorized', 'vault_unavailable'].includes(code) ? 'vault' : 'retry';
  return {
    code, pause, photoId,
    message: error instanceof Error ? error.message.slice(0, 700) : 'Automation paused. Your local collection is still safe.',
    ...(cloud?.retryAfterSeconds ? { retryAt: new Date(now + cloud.retryAfterSeconds * 1000).toISOString() } : {}),
  };
}

/** Injectable controller for tests; normal UI uses the shared useAutomation hook below. */
export function createAutomationController(overrides: Partial<AutomationDependencies> = {}): AutomationController {
  const deps = { ...defaults, ...overrides };
  let stored = emptyStored();
  let ready = false;
  let mounts = 0;
  let stopListening: (() => void) | undefined;
  let initialized: Promise<void> | undefined;
  let refreshing: Promise<void> | undefined;
  let refreshAgain = false;
  let runner = false;
  let processing: string | null = null;
  let syncing = false;
  let otherTab = false;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let latest: LibrarySnapshot = { photos: [], cats: [], collections: [] };
  let fingerprint: string | null = null;
  let dirtySince: number | null = null;
  let dueAt: number | null = null;
  const listeners = new Set<() => void>();
  let snapshot: AutomationSnapshot = {
    options: { ...OPTIONS },
    status: { ready: false, pending: 0, processing: null, syncing: false, syncPending: false, error: null, errorCode: null, paused: 'disabled', retryAt: null, lastSync: null, appOpenOnly: true },
  };

  function publish() {
    const problem = stored.failures.sync || stored.failures.analysis;
    const enabled = stored.options.autoAnalyzeNewImports || stored.options.autoSyncMetadata;
    snapshot = {
      options: { ...stored.options },
      status: {
        ready, pending: stored.queue.length, processing, syncing,
        syncPending: stored.options.autoSyncMetadata && fingerprint !== stored.lastFingerprint,
        error: problem?.message || null,
        errorCode: problem?.code || null,
        paused: !enabled ? 'disabled' : !deps.online() ? 'offline' : problem?.pause || (otherTab ? 'another-tab' : null),
        retryAt: problem?.retryAt || null,
        lastSync: stored.lastSync, appOpenOnly: true,
      },
    };
    listeners.forEach(listener => listener());
  }
  async function mutate(change: (current: StoredAutomation) => StoredAutomation) {
    stored = await deps.update(change);
    publish();
    deps.broadcast();
  }
  async function initialize() {
    initialized ??= (async () => {
      stored = sanitize(await deps.read());
      ready = true;
      publish();
    })().catch(error => { initialized = undefined; throw error; });
    await initialized;
  }
  async function setFailure(scope: Scope, error: unknown, photoId?: string) {
    await mutate(current => ({ ...current, failures: { ...current.failures, [scope]: failure(error, deps.now(), photoId) } }));
  }
  function plan() {
    if (timer) clearTimeout(timer);
    timer = undefined;
    if (!mounts || runner || !ready || !deps.online()) return;
    const analysisReady = stored.options.autoAnalyzeNewImports && stored.queue.length > 0 && !stored.failures.analysis;
    const syncReady = stored.options.autoSyncMetadata && fingerprint !== stored.lastFingerprint && !stored.failures.sync && dueAt !== null;
    if (!analysisReady && !syncReady) return;
    const wait = otherTab ? 5_000 : analysisReady ? 0 : Math.max(0, dueAt! - deps.now());
    timer = setTimeout(() => { timer = undefined; void pump().catch(handleInternalError); }, wait);
  }
  async function handleInternalError(error: unknown) {
    try {
      await setFailure(stored.options.autoSyncMetadata ? 'sync' : 'analysis', error);
    } catch {
      snapshot = { ...snapshot, status: { ...snapshot.status, error: 'Automation could not save its progress. Keep a ZIP backup and reopen the app.', errorCode: 'storage_error', paused: 'retry' } };
      listeners.forEach(listener => listener());
    }
  }
  async function scan() {
    await initialize();
    stored = sanitize(await deps.read());
    if (!stored.options.autoAnalyzeNewImports && !stored.options.autoSyncMetadata) {
      fingerprint = null; dirtySince = null; dueAt = null; publish(); return;
    }
    latest = await deps.loadLibrary();
    const existing = new Map(latest.photos.map(photo => [photo.id, photo]));
    if (stored.options.autoAnalyzeNewImports) {
      const previousQueue = new Set(stored.queue);
      const previousKnown = new Set(stored.seenPhotoIds);
      const known = new Set(stored.seenPhotoIds.filter(id => existing.has(id)));
      const queue = stored.queue.filter(id => {
        const photo = existing.get(id);
        return photo && !photo.analysis && photo.analysisStatus !== 'complete';
      });
      const pending = new Set(queue);
      for (const photo of [...latest.photos].sort((a, b) => a.importedAt.localeCompare(b.importedAt))) {
        if (known.has(photo.id)) continue;
        if (photo.analysis || photo.analysisStatus === 'complete') { known.add(photo.id); continue; }
        if (queue.length < QUEUE_LIMIT) { if (!pending.has(photo.id)) queue.push(photo.id); pending.add(photo.id); known.add(photo.id); }
      }
      const seen = [...known].sort();
      const analysisError = stored.failures.analysis;
      const resolved = analysisError?.photoId && !queue.includes(analysisError.photoId)
        && !['rate_limited', 'timeout', 'network_error', 'analysis_unavailable'].includes(analysisError.code);
      if (JSON.stringify(queue) !== JSON.stringify(stored.queue) || JSON.stringify(seen) !== JSON.stringify(stored.seenPhotoIds) || resolved) {
        await mutate(current => {
          // Recheck options atomically in case another tab disabled automation.
          if (!current.options.autoAnalyzeNewImports) return current;
          const failures = { ...current.failures };
          if (resolved) delete failures.analysis;
          // A scan may overlap another tab completing or explicitly enqueuing a
          // picture. Preserve those changes instead of resurrecting finished work.
          const mergedQueue = queue.filter(id => (!previousQueue.has(id) || current.queue.includes(id))
            && (previousKnown.has(id) || !current.seenPhotoIds.includes(id) || current.queue.includes(id)));
          for (const id of current.queue) if (!previousQueue.has(id) && !mergedQueue.includes(id) && mergedQueue.length < QUEUE_LIMIT) mergedQueue.push(id);
          const mergedKnown = new Set(seen);
          for (const id of current.seenPhotoIds) if (!previousKnown.has(id)) mergedKnown.add(id);
          return { ...current, queue: mergedQueue, seenPhotoIds: [...mergedKnown].sort(), failures };
        });
      }
    }
    const nextFingerprint = stored.options.autoSyncMetadata ? await automationFingerprint(latest) : null;
    if (stored.options.autoSyncMetadata && nextFingerprint !== stored.lastFingerprint) {
      dirtySince ??= deps.now();
      if (nextFingerprint !== fingerprint || dueAt === null) {
        dueAt = Math.min(deps.now() + deps.debounceMs, dirtySince + deps.maxWaitMs);
      }
    } else { dirtySince = null; dueAt = null; }
    fingerprint = nextFingerprint;
    publish();
  }
  async function refresh() {
    if (refreshing) { refreshAgain = true; return refreshing; }
    refreshing = (async () => {
      do { refreshAgain = false; await scan(); } while (refreshAgain);
    })().finally(() => { refreshing = undefined; plan(); });
    return refreshing;
  }
  async function validVault() {
    const vault = await deps.getVault();
    if (!vault) throw new CloudError('Reconnect a private vault in Settings before resuming automation.', 'vault_required', 401);
    if (vault.vaultId !== stored.vaultId) throw new CloudError('The connected vault changed. Review your automation choices before sending anything to this vault.', 'vault_changed', 409);
    return vault;
  }
  async function pump() {
    if (runner || !mounts || !deps.online()) return;
    runner = true;
    try {
      const acquired = await deps.workLock(async () => {
        otherTab = false;
        await scan();
        if (!mounts || !deps.online()) return;
        const shouldSync = stored.options.autoSyncMetadata && fingerprint !== stored.lastFingerprint && !stored.failures.sync && dueAt !== null && dueAt <= deps.now();
        const photoId = stored.options.autoAnalyzeNewImports && !stored.failures.analysis ? stored.queue[0] : undefined;
        if (!shouldSync && !photoId) return;
        const scope: Scope = shouldSync ? 'sync' : 'analysis';
        try {
          const vault = await validVault();
          stored = sanitize(await deps.read());
          if (stored.vaultId !== vault.vaultId || (scope === 'sync' ? !stored.options.autoSyncMetadata : !stored.options.autoAnalyzeNewImports || !stored.queue.includes(photoId!))) return;
          if (scope === 'sync') {
            const sentFingerprint = fingerprint;
            syncing = true; publish();
            await deps.syncMetadata(syncableSnapshot(latest), vault.vaultId);
            await mutate(current => current.vaultId === vault.vaultId ? { ...current, lastFingerprint: sentFingerprint, lastSync: new Date(deps.now()).toISOString() } : current);
            dirtySince = null; dueAt = null;
          } else {
            const photo = latest.photos.find(item => item.id === photoId);
            if (!photo) return;
            processing = photo.id; publish();
            const result = await deps.analyzePhoto(photo, vault.vaultId);
            stored = sanitize(await deps.read());
            const stillExists = (await deps.loadLibrary()).photos.some(item => item.id === photo.id);
            if (stored.options.autoAnalyzeNewImports && stored.vaultId === vault.vaultId && stored.queue.includes(photo.id) && stillExists) {
              await deps.applyAnalysis(photo.id, { tags: result.suggestion.tags, description: result.suggestion.caption, model: result.model, source: 'cloud' });
            }
            await mutate(current => ({ ...current, queue: current.queue.filter(id => id !== photo.id) }));
          }
        } catch (error) {
          const offlineNetwork = !deps.online() && error instanceof CloudError && error.code === 'network_error';
          if (!offlineNetwork) await setFailure(scope, error, scope === 'analysis' ? photoId : undefined);
        } finally { processing = null; syncing = false; publish(); }
      });
      if (!acquired) { otherTab = true; publish(); }
    } finally {
      runner = false;
      if (mounts) await refresh();
    }
  }
  async function reviewCloud(vault: CloudVault, approval: AutomationApproval) {
    const remote = await deps.getCloudMetadata(vault.vaultId);
    const localFingerprint = await automationFingerprint(await deps.loadLibrary());
    const remoteFingerprint = await automationFingerprint(remote.snapshot);
    const changed = isNonempty(remote.snapshot) && localFingerprint !== remoteFingerprint;
    if ((changed || approval.reviewedRevision !== undefined) && approval.reviewedRevision !== remote.revision) {
      throw new AutomationReviewError(remote.revision, remote.snapshot);
    }
    const refreshed = await deps.recoverVault(vault.recoveryKey);
    if (refreshed.revision !== remote.revision) {
      const newer = await deps.getCloudMetadata(vault.vaultId);
      throw new AutomationReviewError(newer.revision, newer.snapshot);
    }
    return { vault: refreshed, same: localFingerprint === remoteFingerprint, fingerprint: localFingerprint };
  }
  async function setOptions(next: Partial<AutomationOptions>, approval: AutomationApproval = {}) {
    await initialize();
    stored = sanitize(await deps.read());
    const options = { ...stored.options, ...next };
    const enablingAnalysis = options.autoAnalyzeNewImports && !stored.options.autoAnalyzeNewImports;
    const enablingSync = options.autoSyncMetadata && !stored.options.autoSyncMetadata;
    const existingVault = await deps.getVault();
    const requestedOn = next.autoAnalyzeNewImports === true || next.autoSyncMetadata === true;
    const bindingChanged = requestedOn && existingVault?.vaultId !== stored.vaultId;
    const reviewRequested = approval.reviewedRevision !== undefined;
    const authorizedConnection = enablingAnalysis || enablingSync || bindingChanged || reviewRequested;
    if ((enablingAnalysis || enablingSync || bindingChanged || reviewRequested) && approval.consent !== true) {
      throw new CloudError('Choose whether Mewseum may send new previews or library details automatically while the app is open.', 'consent_required', 400);
    }
    let vault = existingVault;
    let reviewed: Awaited<ReturnType<typeof reviewCloud>> | undefined;
    if (enablingAnalysis || enablingSync || bindingChanged || reviewRequested) {
      vault ??= await deps.createVault();
      if (options.autoSyncMetadata && (enablingSync || bindingChanged || reviewRequested)) reviewed = await reviewCloud(vault, approval);
    }
    const baseline = enablingAnalysis ? (await deps.loadLibrary()).photos.map(photo => photo.id).sort() : undefined;
    await mutate(current => {
      const finalOptions = { ...current.options, ...next };
      const failures = { ...current.failures };
      if (!finalOptions.autoAnalyzeNewImports || enablingAnalysis || bindingChanged) delete failures.analysis;
      if (!finalOptions.autoSyncMetadata || enablingSync || bindingChanged || reviewed) delete failures.sync;
      return {
        ...current, options: finalOptions,
        vaultId: authorizedConnection ? vault?.vaultId || current.vaultId : current.vaultId,
        queue: finalOptions.autoAnalyzeNewImports ? current.queue : [],
        seenPhotoIds: baseline || current.seenPhotoIds,
        failures,
        lastFingerprint: reviewed?.same ? reviewed.fingerprint : reviewed ? null : current.lastFingerprint,
      };
    });
    otherTab = false;
    await refresh();
    return snapshot;
  }
  async function enqueueImported(photos: readonly PhotoRecord[] | readonly string[]) {
    await initialize();
    stored = sanitize(await deps.read());
    if (!stored.options.autoAnalyzeNewImports) return 0;
    const requested = new Set(photos.map(photo => typeof photo === 'string' ? photo : photo.id));
    const library = await deps.loadLibrary();
    const eligible = library.photos.filter(photo => requested.has(photo.id) && !photo.analysis && photo.analysisStatus !== 'complete');
    let added = 0;
    await mutate(current => {
      if (!current.options.autoAnalyzeNewImports) return current;
      const queue = [...current.queue]; const known = new Set(current.seenPhotoIds);
      for (const photo of eligible) {
        if (!queue.includes(photo.id) && queue.length < QUEUE_LIMIT) { queue.push(photo.id); added++; }
        if (queue.includes(photo.id)) known.add(photo.id);
      }
      return { ...current, queue, seenPhotoIds: [...known].sort() };
    });
    await refresh();
    return added;
  }
  async function retry(approval: AutomationApproval = {}) {
    await initialize();
    stored = sanitize(await deps.read());
    const failures = Object.values(stored.failures);
    const waitUntil = Math.max(0, ...failures.map(item => item?.retryAt ? new Date(item.retryAt).valueOf() : 0));
    if (waitUntil > deps.now()) {
      throw new CloudError('The service asked this queue to wait. Retry after ' + new Date(waitUntil).toLocaleTimeString() + '.', 'rate_limited', 429, Math.ceil((waitUntil - deps.now()) / 1000));
    }
    const vault = await validVault();
    if (stored.options.autoSyncMetadata && ['revision_conflict', 'cloud_review_required'].includes(stored.failures.sync?.code || '')) {
      if (approval.consent !== true) {
        const remote = await deps.getCloudMetadata(vault.vaultId);
        throw new AutomationReviewError(remote.revision, remote.snapshot);
      }
      await reviewCloud(vault, approval);
    }
    await mutate(current => ({ ...current, failures: {} }));
    otherTab = false;
    await refresh();
    return snapshot;
  }

  return {
    getSnapshot: () => snapshot,
    subscribe(listener) { listeners.add(listener); return () => { listeners.delete(listener); }; },
    start() {
      mounts++;
      if (mounts === 1) {
        stopListening = deps.listen(() => { void refresh().catch(handleInternalError); });
        void refresh().catch(handleInternalError);
      }
      let stopped = false;
      return () => {
        if (stopped) return;
        stopped = true; mounts--;
        if (mounts === 0) { stopListening?.(); stopListening = undefined; if (timer) clearTimeout(timer); timer = undefined; }
      };
    },
    setOptions, enqueueImported, retry, refresh,
  };
}

let shared: AutomationController | undefined;
function sharedController() { return shared ??= createAutomationController(); }

/** App-open automation only. No service-worker/background execution is claimed. */
export function useAutomation() {
  const controller = sharedController();
  const state = useSyncExternalStore(controller.subscribe, controller.getSnapshot, controller.getSnapshot);
  useEffect(() => controller.start(), [controller]);
  return {
    ...state,
    setOptions: controller.setOptions,
    enqueueImported: controller.enqueueImported,
    retry: controller.retry,
    refresh: controller.refresh,
  };
}
export type Automation = ReturnType<typeof useAutomation>;

