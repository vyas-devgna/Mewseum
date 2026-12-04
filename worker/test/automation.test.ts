import test from 'node:test';
import assert from 'node:assert/strict';
import { createAutomationController, AutomationReviewError, automationFingerprint } from '../../src/automation.ts';
import { CloudError, metadataSnapshot, type CloudMetadataSnapshot } from '../../src/cloud.ts';
import type { LibrarySnapshot, PhotoRecord } from '../../src/types.ts';

const delay = (ms: number) => new Promise(resolve => setTimeout(resolve, ms));
async function until(condition: () => boolean, message: string, timeout = 2500) {
  const started = Date.now();
  while (!condition()) {
    if (Date.now() - started > timeout) throw new Error('Timed out: ' + message);
    await delay(5);
  }
}
function photo(id: string, index = 0): PhotoRecord {
  return {
    id, fileName: id + '.jpg', mimeType: 'image/jpeg', byteSize: 20, width: 1, height: 1,
    hash: id.padEnd(64, 'a'), original: new Blob(['original']), preview: new Blob(['preview']),
    importedAt: new Date(1_700_000_000_000 + index * 1000).toISOString(), updatedAt: '2026-12-04T00:00:00.000Z',
    caption: '', catIds: ['my-cat'], tags: ['confirmed'], suggestedTags: [], rejectedTags: ['sleepy'],
    favorite: false, storageStatus: 'local', analysisStatus: 'idle',
  };
}
function harness(initial: PhotoRecord[] = [photo('old')]) {
  let persisted: unknown;
  let library: LibrarySnapshot = { photos: initial, cats: [], collections: [] };
  let connected = { vaultId: 'private-test-vault', recoveryKey: 'unit-test-secret-key', revision: 0, apiUrl: 'https://example.test' };
  let remote: { revision: number; snapshot: CloudMetadataSnapshot; updatedAt: string | null } = { revision: 0, snapshot: { photos: [], cats: [], collections: [] }, updatedAt: null };
  let online = true;
  let clockOffset = 0;
  let active = 0;
  let maxActive = 0;
  let createCount = 0;
  let locked = false;
  let analyseImpl = async (_photo: PhotoRecord) => { await delay(8); };
  const analyses: string[] = [];
  const syncs: LibrarySnapshot[] = [];
  const applications: { id: string; result: unknown }[] = [];
  const events = new Set<() => void>();
  const deps = {
    read: async () => structuredClone(persisted),
    update: async (change: (value: any) => any) => {
      const current = persisted ?? { version: 1, options: { autoAnalyzeNewImports: false, autoSyncMetadata: false }, queue: [], seenPhotoIds: [], vaultId: null, lastFingerprint: null, lastSync: null, failures: {} };
      persisted = structuredClone(change(structuredClone(current)));
      return structuredClone(persisted) as any;
    },
    loadLibrary: async () => structuredClone(library),
    getVault: async () => structuredClone(connected),
    createVault: async () => { createCount++; return structuredClone(connected); },
    recoverVault: async (key: string) => { assert.equal(key, connected.recoveryKey); connected.revision = remote.revision; return structuredClone(connected); },
    getCloudMetadata: async () => structuredClone(remote),
    syncMetadata: async (snapshot: LibrarySnapshot) => {
      syncs.push(structuredClone(snapshot));
      if (connected.revision !== remote.revision) throw new CloudError('The other device changed cloud metadata.', 'revision_conflict', 409);
      connected.revision++;
      remote = { revision: connected.revision, snapshot: metadataSnapshot(snapshot), updatedAt: new Date().toISOString() };
      return { revision: connected.revision, synced: true as const, originalsBackedUp: false as const };
    },
    analyzePhoto: async (value: PhotoRecord) => {
      analyses.push(value.id); active++; maxActive = Math.max(maxActive, active);
      try {
        await analyseImpl(value);
        return { suggestion: { caption: 'A cat in a box.', tags: ['box', 'sleepy'], catCount: 1 }, model: 'test-real-call-boundary', cacheHit: false, identity: 'unknown' as const };
      } finally { active--; }
    },
    applyAnalysis: async (id: string, result: { tags: string[]; description: string; model: string; source: 'cloud' }) => {
      applications.push({ id, result: structuredClone(result) });
      const current = library.photos.find(item => item.id === id)!;
      current.suggestedTags = result.tags.filter(tag => !current.tags.includes(tag) && !current.rejectedTags.includes(tag));
      current.analysis = { tags: result.tags, description: result.description, model: result.model, source: result.source, analysedAt: new Date().toISOString() };
      current.analysisStatus = 'complete';
      events.forEach(event => event());
    },
    online: () => online,
    now: () => Date.now() + clockOffset,
    listen: (notify: () => void) => { events.add(notify); return () => { events.delete(notify); }; },
    broadcast: () => {},
    workLock: async (work: () => Promise<void>) => {
      if (locked) return false;
      locked = true;
      try { await work(); return true; } finally { locked = false; }
    },
    debounceMs: 20,
    maxWaitMs: 60,
  };
  return {
    deps, analyses, syncs, applications,
    get store() { return persisted as any; },
    get library() { return library; }, set library(value) { library = value; },
    get remote() { return remote; }, set remote(value) { remote = value; },
    get vault() { return connected; },
    get maxActive() { return maxActive; },
    get createCount() { return createCount; },
    set online(value: boolean) { online = value; },
    set analysis(value: typeof analyseImpl) { analyseImpl = value; },
    advance(ms: number) { clockOffset += ms; },
    emit() { events.forEach(event => event()); },
  };
}

test('automation defaults off and requires opt-in; existing photos are not silently queued', async () => {
  const env = harness(); const controller = createAutomationController(env.deps); const stop = controller.start();
  try {
    await controller.refresh();
    assert.deepEqual(controller.getSnapshot().options, { autoAnalyzeNewImports: false, autoSyncMetadata: false });
    assert.equal(await controller.enqueueImported(env.library.photos), 0);
    await delay(30); assert.equal(env.analyses.length, 0); assert.equal(env.syncs.length, 0);
    await assert.rejects(() => controller.setOptions({ autoAnalyzeNewImports: true }), error => (error as CloudError).code === 'consent_required');
    await controller.setOptions({ autoAnalyzeNewImports: true }, { consent: true });
    await delay(30); assert.equal(env.analyses.length, 0);
    assert.equal(controller.getSnapshot().status.appOpenOnly, true);
  } finally { stop(); }
});

test('disabling preview automation clears pending work and discards a result already in flight', async () => {
  const env = harness(); let release: () => void = () => {};
  env.analysis = async () => new Promise<void>(resolve => { release = resolve; });
  const controller = createAutomationController(env.deps); const stop = controller.start();
  try {
    await controller.setOptions({ autoAnalyzeNewImports: true }, { consent: true });
    env.library.photos.push(photo('first', 1), photo('second', 2)); await controller.refresh();
    await until(() => env.analyses.length === 1, 'in-flight preview');
    await controller.setOptions({ autoAnalyzeNewImports: false });
    assert.equal(controller.getSnapshot().status.pending, 0);
    release();
    await until(() => controller.getSnapshot().status.processing === null, 'in-flight completion');
    await delay(30);
    assert.equal(env.analyses.length, 1); assert.equal(env.applications.length, 0);
    assert.equal(controller.getSnapshot().status.paused, 'disabled');
  } finally { release(); stop(); }
});


test('new imports run sequentially, explicit old-photo queuing works, and confirmed decisions are preserved', async () => {
  const env = harness(); const controller = createAutomationController(env.deps); const stop = controller.start();
  try {
    await controller.setOptions({ autoAnalyzeNewImports: true }, { consent: true });
    env.library.photos.push(photo('new-1', 1), photo('new-2', 2));
    await controller.refresh();
    await until(() => env.applications.length === 2 && controller.getSnapshot().status.pending === 0, 'new photo queue');
    assert.deepEqual(env.analyses, ['new-1', 'new-2']); assert.equal(env.maxActive, 1);
    assert.deepEqual(env.library.photos[1].tags, ['confirmed']);
    assert.deepEqual(env.library.photos[1].catIds, ['my-cat']);
    assert.deepEqual(env.library.photos[1].rejectedTags, ['sleepy']);
    assert.deepEqual(env.library.photos[1].suggestedTags, ['box']);
    assert.equal(await controller.enqueueImported([env.library.photos[0]]), 1);
    await until(() => env.applications.length === 3 && controller.getSnapshot().status.pending === 0, 'explicit existing photos');
    assert.equal(JSON.stringify(env.store).includes('unit-test-secret-key'), false);
    assert.equal(JSON.stringify(env.store).includes('original bytes'), false);
  } finally { stop(); }
});

test('offline queue persists across reopening and resumes only while the app is mounted', async () => {
  const env = harness(); const first = createAutomationController(env.deps); let stop = first.start();
  await first.setOptions({ autoAnalyzeNewImports: true }, { consent: true });
  env.online = false;
  env.library.photos.push(photo('later', 1));
  await first.enqueueImported(['later']);
  assert.equal(first.getSnapshot().status.paused, 'offline');
  assert.deepEqual(env.store.queue, ['later']);
  stop();
  env.online = true;
  await delay(30); assert.equal(env.analyses.length, 0);
  const reopened = createAutomationController(env.deps); stop = reopened.start();
  try {
    await until(() => env.applications.length === 1 && reopened.getSnapshot().status.pending === 0, 'persisted queue after reopen');
    assert.deepEqual(env.analyses, ['later']);
  } finally { stop(); }
});

test('rate limits pause durable analysis without repeated requests and require an explicit retry after cooldown', async () => {
  const env = harness(); let first = true;
  env.analysis = async () => { if (first) { first = false; throw new CloudError('Daily preview allowance reached.', 'rate_limited', 429, 60); } };
  const controller = createAutomationController(env.deps); const stop = controller.start();
  try {
    await controller.setOptions({ autoAnalyzeNewImports: true }, { consent: true });
    env.library.photos.push(photo('limited', 1)); await controller.refresh();
    await until(() => controller.getSnapshot().status.paused === 'rate-limit', 'rate pause');
    await controller.refresh(); await controller.refresh(); await delay(30);
    assert.equal(env.analyses.length, 1); assert.deepEqual(env.store.queue, ['limited']);
    await assert.rejects(() => controller.retry(), error => (error as CloudError).status === 429);
    env.advance(61_000);
    await controller.refresh(); await delay(30); assert.equal(env.analyses.length, 1);
    await controller.retry();
    await until(() => env.applications.length === 1, 'user retry');
    assert.equal(env.analyses.length, 2);
  } finally { stop(); }
});

test('timeouts remain paused after reopening until the user retries', async () => {
  const env = harness();
  env.analysis = async () => { throw new CloudError('The request timed out.', 'timeout'); };
  const first = createAutomationController(env.deps); let stop = first.start();
  await first.setOptions({ autoAnalyzeNewImports: true }, { consent: true });
  env.library.photos.push(photo('timeout', 1)); await first.refresh();
  await until(() => first.getSnapshot().status.errorCode === 'timeout', 'timeout pause');
  stop();
  const reopened = createAutomationController(env.deps); stop = reopened.start();
  try {
    await reopened.refresh(); await delay(30); assert.equal(env.analyses.length, 1);
    env.analysis = async () => {};
    await reopened.retry();
    await until(() => env.applications.length === 1, 'timeout explicit retry');
    assert.equal(env.analyses.length, 2);
  } finally { stop(); }
});

test('nonempty remote metadata needs explicit review before auto-sync can be enabled', async () => {
  const env = harness();
  env.remote = { revision: 3, snapshot: metadataSnapshot({ photos: [photo('remote')], cats: [], collections: [] }), updatedAt: null };
  const controller = createAutomationController(env.deps); const stop = controller.start();
  try {
    await assert.rejects(
      () => controller.setOptions({ autoSyncMetadata: true }, { consent: true }),
      error => error instanceof AutomationReviewError && error.remoteRevision === 3 && error.remoteCounts.photos === 1,
    );
    assert.equal(controller.getSnapshot().options.autoSyncMetadata, false);
    assert.equal(env.syncs.length, 0);
    await assert.rejects(() => controller.setOptions({ autoSyncMetadata: true }, { consent: true, reviewedRevision: 2 }), error => error instanceof AutomationReviewError);
    await controller.setOptions({ autoSyncMetadata: true }, { consent: true, reviewedRevision: 3 });
    await until(() => env.syncs.length === 1 && !controller.getSnapshot().status.syncPending, 'approved metadata sync');
    assert.equal(env.remote.snapshot.photos[0].id, 'old');
    assert.ok(controller.getSnapshot().status.lastSync);
  } finally { stop(); }
});

test('metadata debounce ignores processing flags, timestamps, and private preferences but saves actual edits', async () => {
  const env = harness(); const controller = createAutomationController(env.deps); const stop = controller.start();
  try {
    await controller.setOptions({ autoSyncMetadata: true }, { consent: true });
    await until(() => env.syncs.length === 1 && !controller.getSnapshot().status.syncPending, 'initial auto-sync');
    const before = await automationFingerprint(env.library);
    env.library.photos[0].analysisStatus = 'processing';
    env.library.photos[0].updatedAt = new Date().toISOString();
    env.library.photos[0].error = 'UI progress only';
    assert.equal(await automationFingerprint(env.library), before);
    await controller.refresh(); await delay(40); assert.equal(env.syncs.length, 1);
    for (const caption of ['One', 'Two', 'Final caption']) {
      env.library.photos[0].caption = caption; await controller.refresh();
    }
    await until(() => env.syncs.length === 2, 'debounced actual edit');
    assert.equal(env.syncs[1].photos[0].caption, 'Final caption');
    assert.equal(env.syncs[1].photos[0].analysisStatus, 'idle');
    assert.equal(env.syncs[1].photos[0].error, undefined);
  } finally { stop(); }
});

test('sync conflicts pause without force overwriting; explicit reviewed revision resumes safely', async () => {
  const env = harness(); const controller = createAutomationController(env.deps); const stop = controller.start();
  try {
    await controller.setOptions({ autoSyncMetadata: true }, { consent: true });
    await until(() => env.syncs.length === 1 && !controller.getSnapshot().status.syncPending, 'initial metadata sync');
    env.remote.revision++;
    env.remote.snapshot.photos[0].caption = 'Other device edits';
    env.library.photos[0].caption = 'Local edits'; await controller.refresh();
    await until(() => controller.getSnapshot().status.paused === 'conflict', 'sync conflict pause');
    assert.equal(env.remote.snapshot.photos[0].caption, 'Other device edits');
    await controller.refresh(); await delay(40); assert.equal(env.syncs.length, 2);
    await assert.rejects(() => controller.retry(), error => error instanceof AutomationReviewError && error.remoteRevision === 2);
    assert.equal(env.syncs.length, 2);
    await controller.retry({ consent: true, reviewedRevision: 2 });
    await until(() => env.syncs.length === 3 && !controller.getSnapshot().status.syncPending, 'reviewed sync retry');
    assert.equal(env.remote.snapshot.photos[0].caption, 'Local edits');
  } finally { stop(); }
});

test('a changed vault cannot receive queued previews implicitly; disabling remains possible', async () => {
  const env = harness(); const controller = createAutomationController(env.deps); const stop = controller.start();
  try {
    await controller.setOptions({ autoAnalyzeNewImports: true, autoSyncMetadata: true }, { consent: true });
    env.online = false;
    env.library.photos.push(photo('private-new', 1)); await controller.refresh();
    env.vault.vaultId = 'another-vault';
    env.online = true; await controller.refresh();
    await until(() => controller.getSnapshot().status.paused === 'vault', 'vault change pause');
    assert.equal(env.analyses.length, 0);
    await controller.setOptions({ autoAnalyzeNewImports: false });
    assert.equal(controller.getSnapshot().options.autoAnalyzeNewImports, false);
    assert.equal(env.store.vaultId, 'private-test-vault');
    assert.equal(env.createCount, 0);
    await controller.setOptions({ autoSyncMetadata: false });
    assert.equal(controller.getSnapshot().status.paused, 'disabled');
  } finally { stop(); }
});

