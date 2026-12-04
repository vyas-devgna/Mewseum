import type { AnalysisObservation, CatProfile, CollectionRecord, ImportResult, LibrarySnapshot, PhotoRecord } from '../types';
import { getDatabase, notifyLibraryChange } from './db';
import { MAX_IMPORT_FILES, inspectMedia, prepareMedia, sha256 } from './images';
import { cleanTags, normalizeTag, collectionPhotos } from './search';

export { LIBRARY_CHANGE_EVENT, getPreference, setPreference, deletePreference } from './db';
export { exportArchive, restoreArchive } from './archive';
export type { ArchiveExportOptions } from './archive';
export { searchPhotos, collectionPhotos, visibleTags, curateExhibition } from './search';

const unique = (values: readonly string[]) => [...new Set(values.filter((value) => typeof value === 'string' && value.length <= 100))];
const now = () => new Date().toISOString();
const text = (value: unknown, limit: number) => typeof value === 'string' ? value.trim().slice(0, limit) : '';

export async function loadLibrary(): Promise<LibrarySnapshot> {
  const db = await getDatabase();
  const tx = db.transaction(['photos', 'cats', 'collections'], 'readonly');
  const [photos, cats, collections] = await Promise.all([
    tx.objectStore('photos').getAll(), tx.objectStore('cats').getAll(), tx.objectStore('collections').getAll(),
  ]);
  await tx.done;
  return {
    photos: photos.sort((a, b) => b.importedAt.localeCompare(a.importedAt)),
    cats: cats.sort((a, b) => a.createdAt.localeCompare(b.createdAt)),
    collections: collections.sort((a, b) => b.createdAt.localeCompare(a.createdAt)),
  };
}

export function friendlyStorageError(error: unknown): string {
  if (error instanceof Error && error.name === 'QuotaExceededError') {
    return 'Your browser storage is full. Export a backup, free some space, and try again.';
  }
  return error instanceof Error ? error.message : 'This file could not be saved. Please try again.';
}

export async function importFiles(
  input: File[] | FileList,
  options: { onProgress?: (complete: number, total: number, fileName: string) => void } = {},
): Promise<ImportResult> {
  const files = Array.from(input);
  if (files.length > MAX_IMPORT_FILES) throw new Error(`Please import up to ${MAX_IMPORT_FILES} photos and videos at a time.`);
  const result: ImportResult = { imported: [], duplicates: [], errors: [] };
  const db = await getDatabase();
  for (let index = 0; index < files.length; index++) {
    const file = files[index];
    try {
      await inspectMedia(file, file.name);
      const hash = await sha256(file);
      const existing = await db.getFromIndex('photos', 'by-hash', hash);
      if (existing) {
        result.duplicates.push(existing);
      } else {
        // Only new originals need decoding and thumbnail work.
        const prepared = await prepareMedia(file, file.name);
        const timestamp = now();
        const photo: PhotoRecord = {
          id: crypto.randomUUID(), fileName: file.name.slice(0, 255), mimeType: prepared.mimeType,
          mediaType: prepared.mediaType, duration: prepared.duration,
          byteSize: file.size, width: prepared.width, height: prepared.height, hash,
          original: file.slice(0, file.size, prepared.mimeType), preview: prepared.preview,
          importedAt: timestamp, capturedAt: prepared.capturedAt, updatedAt: timestamp,
          caption: '', catIds: [], tags: [], suggestedTags: [], rejectedTags: [], favorite: false,
          storageStatus: 'local', analysisStatus: 'idle', isDemo: false,
        };
        try {
          await db.add('photos', photo);
          result.imported.push(photo);
        } catch (error) {
          // Concurrent tabs may race; the unique content hash keeps the archive consistent.
          if (error instanceof Error && error.name === 'ConstraintError') {
            const duplicate = await db.getFromIndex('photos', 'by-hash', hash);
            if (duplicate) result.duplicates.push(duplicate);
            else throw error;
          } else throw error;
        }
      }
    } catch (error) {
      result.errors.push({ fileName: file.name, message: friendlyStorageError(error) });
    }
    options.onProgress?.(index + 1, files.length, file.name);
  }
  if (result.imported.length) notifyLibraryChange();
  return result;
}

export type PhotoPatch = Partial<Pick<PhotoRecord,
  'caption' | 'catIds' | 'tags' | 'suggestedTags' | 'rejectedTags' | 'ocrText' | 'sourceUrl' | 'favorite' |
  'capturedAt' | 'storageStatus' | 'analysisStatus' | 'analysis' | 'cloudId' | 'error'
>>;

export async function updatePhoto(id: string, patch: PhotoPatch): Promise<PhotoRecord> {
  const db = await getDatabase();
  const tx = db.transaction(['photos', 'cats'], 'readwrite');
  const photo = await tx.objectStore('photos').get(id);
  if (!photo) { await tx.done; throw new Error('This picture is no longer in your archive.'); }
  const updated = { ...photo, updatedAt: now() };
  if (patch.caption !== undefined) updated.caption = text(patch.caption, 4000);
  if (patch.catIds !== undefined) {
    const cats = new Set((await tx.objectStore('cats').getAllKeys()));
    updated.catIds = unique(patch.catIds).filter((catId) => cats.has(catId));
  }
  if (patch.tags !== undefined) updated.tags = cleanTags(patch.tags);
  if (patch.suggestedTags !== undefined) updated.suggestedTags = cleanTags(patch.suggestedTags);
  if (patch.rejectedTags !== undefined) updated.rejectedTags = cleanTags(patch.rejectedTags);
  if (patch.ocrText !== undefined) updated.ocrText = text(patch.ocrText, 15000);
  if (patch.sourceUrl !== undefined) {
    const source = text(patch.sourceUrl, 2048);
    if (source) {
      let url: URL;
      try { url = new URL(source); } catch { throw new Error('Use a full http or https source link.'); }
      if (!['http:', 'https:'].includes(url.protocol)) throw new Error('Use an http or https source link.');
      updated.sourceUrl = url.toString();
    } else delete updated.sourceUrl;
  }
  if (patch.favorite !== undefined) updated.favorite = Boolean(patch.favorite);
  if (patch.capturedAt !== undefined) {
    if (patch.capturedAt && Number.isNaN(new Date(patch.capturedAt).valueOf())) throw new Error('Choose a valid photo date.');
    updated.capturedAt = patch.capturedAt || undefined;
  }
  if (patch.storageStatus !== undefined && ['local', 'uploading', 'backed-up', 'error'].includes(patch.storageStatus)) updated.storageStatus = patch.storageStatus;
  if (patch.analysisStatus !== undefined && ['idle', 'processing', 'complete', 'failed'].includes(patch.analysisStatus)) updated.analysisStatus = patch.analysisStatus;
  if (patch.analysis !== undefined) updated.analysis = patch.analysis;
  if (patch.cloudId !== undefined) updated.cloudId = text(patch.cloudId, 200) || undefined;
  if (patch.error !== undefined) updated.error = text(patch.error, 1000) || undefined;
  updated.suggestedTags = updated.suggestedTags.filter((tag) => !updated.rejectedTags.includes(normalizeTag(tag)) && !updated.tags.includes(normalizeTag(tag)));
  await tx.objectStore('photos').put(updated);
  await tx.done;
  notifyLibraryChange();
  return updated;
}

export async function deletePhoto(id: string): Promise<void> {
  const db = await getDatabase();
  const tx = db.transaction(['photos', 'cats', 'collections'], 'readwrite');
  await tx.objectStore('photos').delete(id);
  const collections = await tx.objectStore('collections').getAll();
  for (const collection of collections) {
    if (collection.photoIds.includes(id) || collection.excludedPhotoIds.includes(id)) {
      await tx.objectStore('collections').put({ ...collection, photoIds: collection.photoIds.filter((photoId) => photoId !== id), excludedPhotoIds: collection.excludedPhotoIds.filter((photoId) => photoId !== id), updatedAt: now() });
    }
  }
  for (const cat of await tx.objectStore('cats').getAll()) {
    if (cat.coverPhotoId === id) await tx.objectStore('cats').put({ ...cat, coverPhotoId: undefined, updatedAt: now() });
  }
  await tx.done;
  notifyLibraryChange();
}

export type CatInput = Pick<CatProfile, 'name'> & Partial<Pick<CatProfile, 'nickname' | 'aliases' | 'note' | 'coverPhotoId'>>;

function sanitizeCat(input: CatInput) {
  const name = text(input.name, 100);
  if (!name) throw new Error('Give this cat a name first.');
  return { name, nickname: text(input.nickname, 100), aliases: unique(input.aliases ?? []).map((alias) => alias.trim()).filter(Boolean).slice(0, 15), note: text(input.note, 2000), coverPhotoId: input.coverPhotoId };
}

export async function createCat(input: CatInput): Promise<CatProfile> {
  const timestamp = now();
  const cat: CatProfile = { ...sanitizeCat(input), id: crypto.randomUUID(), createdAt: timestamp, updatedAt: timestamp };
  await (await getDatabase()).add('cats', cat);
  notifyLibraryChange();
  return cat;
}

export async function updateCat(id: string, patch: Partial<CatInput>): Promise<CatProfile> {
  const db = await getDatabase();
  const tx = db.transaction('cats', 'readwrite');
  const current = await tx.store.get(id);
  if (!current) { await tx.done; throw new Error('This cat profile no longer exists.'); }
  const updated = { ...current, ...sanitizeCat({ ...current, ...patch }), updatedAt: now() };
  await tx.store.put(updated);
  await tx.done;
  notifyLibraryChange();
  return updated;
}

export async function deleteCat(id: string): Promise<void> {
  const db = await getDatabase();
  const tx = db.transaction(['photos', 'cats', 'collections'], 'readwrite');
  await tx.objectStore('cats').delete(id);
  const photos = await tx.objectStore('photos').getAll();
  for (const photo of photos) {
    if (photo.catIds.includes(id)) await tx.objectStore('photos').put({ ...photo, catIds: photo.catIds.filter((catId) => catId !== id), updatedAt: now() });
  }
  for (const collection of await tx.objectStore('collections').getAll()) {
    if (collection.rule?.catIds?.includes(id)) {
      // Freeze a rule involving a removed identity, rather than silently widening it.
      const matched = collectionPhotos(collection, photos).map((photo) => photo.id);
      await tx.objectStore('collections').put({ ...collection, photoIds: matched, rule: undefined, updatedAt: now() });
    }
  }
  await tx.done;
  notifyLibraryChange();
}

export type CollectionInput = Pick<CollectionRecord, 'name'> & Partial<Pick<CollectionRecord, 'description' | 'photoIds' | 'excludedPhotoIds' | 'rule' | 'color'>>;

function sanitizeCollection(input: CollectionInput) {
  const name = text(input.name, 100);
  if (!name) throw new Error('Give this collection a name first.');
  const rule = input.rule ? { catIds: unique(input.rule.catIds ?? []), tags: cleanTags(input.rule.tags ?? []), favoritesOnly: Boolean(input.rule.favoritesOnly) } : undefined;
  return { name, description: text(input.description, 2000), photoIds: unique(input.photoIds ?? []), excludedPhotoIds: unique(input.excludedPhotoIds ?? []), rule, color: text(input.color, 30) || undefined };
}

export async function createCollection(input: CollectionInput): Promise<CollectionRecord> {
  const timestamp = now();
  const collection: CollectionRecord = { ...sanitizeCollection(input), id: crypto.randomUUID(), createdAt: timestamp, updatedAt: timestamp };
  await (await getDatabase()).add('collections', collection);
  notifyLibraryChange();
  return collection;
}

export async function updateCollection(id: string, patch: Partial<CollectionInput>): Promise<CollectionRecord> {
  const db = await getDatabase();
  const tx = db.transaction('collections', 'readwrite');
  const current = await tx.store.get(id);
  if (!current) { await tx.done; throw new Error('This collection no longer exists.'); }
  const updated = { ...current, ...sanitizeCollection({ ...current, ...patch }), updatedAt: now() };
  await tx.store.put(updated);
  await tx.done;
  notifyLibraryChange();
  return updated;
}

export async function deleteCollection(id: string): Promise<void> {
  await (await getDatabase()).delete('collections', id);
  notifyLibraryChange();
}

export async function applyAnalysis(id: string, result: {
  tags: string[]; description?: string; ocrText?: string; model: string; version?: string; source?: 'cloud' | 'device';
}): Promise<PhotoRecord> {
  const db = await getDatabase();
  const tx = db.transaction('photos', 'readwrite');
  const current = await tx.store.get(id);
  if (!current) { await tx.done; throw new Error('This picture was removed before analysis finished.'); }
  const tags = cleanTags(result.tags ?? []);
  const observation: AnalysisObservation = { model: text(result.model, 200), version: text(result.version, 100) || undefined, analysedAt: now(), description: text(result.description, 4000), tags, source: result.source ?? 'cloud' };
  const updated: PhotoRecord = {
    ...current, analysis: observation, analysisStatus: 'complete', updatedAt: now(), error: undefined,
    suggestedTags: tags.filter((tag) => !current.tags.includes(tag) && !current.rejectedTags.includes(tag)),
    ocrText: result.ocrText === undefined ? current.ocrText : text(result.ocrText, 15000),
  };
  await tx.store.put(updated);
  await tx.done;
  notifyLibraryChange();
  return updated;
}

async function decideSuggestedTag(id: string, tag: string, accepted: boolean): Promise<PhotoRecord> {
  const db = await getDatabase();
  const tx = db.transaction('photos', 'readwrite');
  const photo = await tx.store.get(id);
  if (!photo) { await tx.done; throw new Error('This picture is no longer in your archive.'); }
  const normalized = normalizeTag(tag);
  const updated: PhotoRecord = {
    ...photo, updatedAt: now(),
    tags: accepted ? cleanTags([...photo.tags, normalized]) : photo.tags.filter((value) => value !== normalized),
    rejectedTags: accepted ? photo.rejectedTags.filter((value) => value !== normalized) : cleanTags([...photo.rejectedTags, normalized]),
    suggestedTags: photo.suggestedTags.filter((value) => value !== normalized),
  };
  await tx.store.put(updated);
  await tx.done;
  notifyLibraryChange();
  return updated;
}

export async function acceptSuggestedTag(id: string, tag: string): Promise<PhotoRecord> {
  return decideSuggestedTag(id, tag, true);
}

export async function rejectSuggestedTag(id: string, tag: string): Promise<PhotoRecord> {
  return decideSuggestedTag(id, tag, false);
}
