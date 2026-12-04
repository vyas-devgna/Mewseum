import { Zip, ZipPassThrough, strToU8, strFromU8, unzip, type Unzipped } from 'fflate';
import type { AnalysisObservation, CatProfile, CollectionRecord, PhotoRecord } from '../types';
import { getDatabase, notifyLibraryChange } from './db';
import { MAX_PHOTO_BYTES, MAX_VIDEO_BYTES, prepareMedia, sha256 } from './images';
import { cleanTags, collectionPhotos } from './search';

const MAX_ARCHIVE_BYTES = 512 * 1024 * 1024;
const MAX_MANIFEST_BYTES = 4 * 1024 * 1024;
const validId = (value: unknown): value is string => typeof value === 'string' && /^[a-zA-Z0-9_-]{1,100}$/.test(value);
const string = (value: unknown, max: number, fallback = '') => typeof value === 'string' ? value.slice(0, max) : fallback;
const stringList = (value: unknown, max = 10000): string[] => Array.isArray(value) ? [...new Set(value.filter((item): item is string => typeof item === 'string' && item.length <= 100))].slice(0, max) : [];
const date = (value: unknown): string => {
  if (typeof value !== 'string' || value.length > 40 || Number.isNaN(new Date(value).valueOf())) throw new Error('The backup contains an invalid date.');
  return value;
};
const record = (value: unknown): Record<string, unknown> => {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('The backup contains an invalid record.');
  return value as Record<string, unknown>;
};

interface ExportedPhoto extends Omit<PhotoRecord, 'original' | 'preview'> { originalPath: string }
interface Manifest {
  format: 'mewseum-archive'; version: 1; exportedAt: string;
  photos: ExportedPhoto[]; cats: CatProfile[]; collections: CollectionRecord[];
}

export interface ArchiveExportOptions {
  /** Omit for a full backup. A selection contains only these originals. */
  photoIds?: readonly string[];
  onProgress?: (complete: number, total: number) => void;
}

/** Stream unchanged originals into a standard ZIP. Secrets and demo pictures are excluded. */
export async function exportArchive(options: ArchiveExportOptions = {}): Promise<Blob> {
  const requested = options.photoIds === undefined ? undefined : [...new Set(options.photoIds)];
  if (requested && !requested.length) throw new Error('Choose at least one photo or video to export.');
  if (requested && (requested.length > 10000 || requested.some((id) => !validId(id)))) throw new Error('Choose up to 10,000 valid photos and videos to export.');
  const db = await getDatabase();
  const tx = db.transaction(['photos', 'cats', 'collections'], 'readonly');
  const [records, allCats, allCollections] = await Promise.all([
    requested ? Promise.all(requested.map((id) => tx.objectStore('photos').get(id))) : tx.objectStore('photos').getAll(),
    tx.objectStore('cats').getAll(),
    tx.objectStore('collections').getAll(),
  ]);
  await tx.done;
  if (requested && records.some((photo) => !photo || (photo as { isDemo?: boolean }).isDemo === true)) {
    throw new Error('Some selected originals are no longer available. Refresh the gallery and try again.');
  }
  let photos = records.filter((photo): photo is PhotoRecord => Boolean(photo) && (photo as { isDemo?: boolean }).isDemo !== true);
  let cats = allCats;
  let collections = allCollections;
  if (requested) {
    const selectedIds = new Set(photos.map((photo) => photo.id));
    const existingCatIds = new Set(allCats.map((cat) => cat.id));
    photos = photos.map((photo) => ({ ...photo, catIds: photo.catIds.filter((id) => existingCatIds.has(id)) }));
    collections = allCollections.flatMap((collection) => {
      const matches = collectionPhotos(collection, photos);
      if (!matches.length) return [];
      const ruleValid = collection.rule?.catIds?.every((id) => existingCatIds.has(id)) ?? true;
      return [{
        ...collection,
        // A broken identity rule must not become a broader rule on recovery.
        rule: ruleValid ? collection.rule : undefined,
        photoIds: ruleValid ? collection.photoIds.filter((id) => selectedIds.has(id)) : matches.map((photo) => photo.id),
        excludedPhotoIds: collection.excludedPhotoIds.filter((id) => selectedIds.has(id)),
      }];
    });
    const relevantCats = new Set([
      ...photos.flatMap((photo) => photo.catIds),
      ...collections.flatMap((collection) => collection.rule?.catIds ?? []),
      ...allCats.filter((cat) => cat.coverPhotoId && selectedIds.has(cat.coverPhotoId)).map((cat) => cat.id),
    ]);
    cats = allCats.filter((cat) => relevantCats.has(cat.id)).map((cat) => ({
      ...cat,
      coverPhotoId: cat.coverPhotoId && selectedIds.has(cat.coverPhotoId) ? cat.coverPhotoId : undefined,
    }));
  }
  if (photos.length > 10000 || cats.length > 1000 || collections.length > 1000) {
    throw new Error('This archive exceeds the current backup record limit. Download originals individually for now.');
  }
  const originalBytes = photos.reduce((sum, photo) => sum + photo.original.size, 0);
  if (originalBytes > MAX_ARCHIVE_BYTES - MAX_MANIFEST_BYTES) {
    throw new Error('This archive is larger than the 512 MB export limit. Export a smaller selection or download originals individually.');
  }
  const exportedPhotos: ExportedPhoto[] = photos.map(({ original: _original, preview: _preview, ...photo }) => ({
    ...photo, originalPath: `originals/${photo.id}.${({ 'image/jpeg': 'jpg', 'image/png': 'png', 'image/webp': 'webp', 'image/gif': 'gif', 'video/mp4': 'mp4', 'video/webm': 'webm', 'video/quicktime': 'mov' } as Record<string, string>)[photo.mimeType] ?? 'img'}`,
  }));
  const manifest: Manifest = { format: 'mewseum-archive', version: 1, exportedAt: new Date().toISOString(), photos: exportedPhotos, cats, collections };
  const manifestBytes = strToU8(JSON.stringify(manifest, null, 2));
  if (manifestBytes.length > MAX_MANIFEST_BYTES) throw new Error('The archive metadata exceeds the current 4 MB backup limit. Download originals individually for now.');
  const estimatedBytes = originalBytes + manifestBytes.length
    + exportedPhotos.reduce((sum, photo) => sum + photo.originalPath.length * 2 + 128, 256);
  if (estimatedBytes > MAX_ARCHIVE_BYTES) throw new Error('This archive exceeds the current 512 MB backup limit. Download originals individually for now.');
  // Make Blob parts as output arrives instead of retaining a second archive's
  // worth of JS ArrayBuffers until the final Blob constructor. The browser
  // still owns the complete output's backing storage: this is not a disk sink.
  const chunks: Blob[] = [];
  let writtenBytes = 0;
  let zipError: Error | undefined;
  let fail: (error: Error) => void = () => {};
  let finish: (value: Blob) => void = () => {};
  const result = new Promise<Blob>((resolve, reject) => { finish = resolve; fail = reject; });
  const zip = new Zip((error, data, final) => {
    if (error) { zipError = error; return; }
    if (zipError) return;
    writtenBytes += data.byteLength;
    if (writtenBytes > MAX_ARCHIVE_BYTES) { zipError = new Error('The completed archive exceeds the current 512 MB backup limit.'); return; }
    chunks.push(new Blob([new Uint8Array(data).buffer]));
    if (final) {
      const archive = new Blob(chunks, { type: 'application/zip' });
      finish(archive);
    }
  });
  try {
    const metadata = new ZipPassThrough('manifest.json');
    zip.add(metadata);
    metadata.push(manifestBytes, true);
    if (zipError) throw zipError;
    for (let index = 0; index < photos.length; index++) {
      const entry = new ZipPassThrough(exportedPhotos[index].originalPath);
      zip.add(entry);
      const reader = photos[index].original.stream().getReader();
      let fullyRead = false;
      try {
        while (true) {
          const chunk = await reader.read();
          if (chunk.done) { fullyRead = true; break; }
          entry.push(chunk.value);
          if (zipError) throw zipError;
        }
      } finally {
        if (!fullyRead) await reader.cancel().catch(() => {});
        reader.releaseLock();
      }
      entry.push(new Uint8Array(0), true);
      if (zipError) throw zipError;
      options.onProgress?.(index + 1, photos.length);
    }
    zip.end();
    if (zipError) throw zipError;
  } catch (error) {
    zip.terminate();
    chunks.length = 0;
    fail(error instanceof Error ? error : new Error('The archive could not be exported.'));
  }
  return result;
}

/** Preflight the central directory before allowing any decompression/allocation. */
export function inspectArchive(bytes: Uint8Array): Map<string, number> {
  if (bytes.length > MAX_ARCHIVE_BYTES) throw new Error('Choose a Mewseum backup smaller than 512 MB.');
  const data = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  let end = -1;
  for (let offset = bytes.length - 22; offset >= Math.max(0, bytes.length - 65557); offset--) {
    if (data.getUint32(offset, true) === 0x06054b50 && offset + 22 + data.getUint16(offset + 20, true) === bytes.length) { end = offset; break; }
  }
  if (end < 0) throw new Error('This is not a complete ZIP backup.');
  if (data.getUint16(end + 4, true) || data.getUint16(end + 6, true)) throw new Error('Split ZIP archives are not supported.');
  const count = data.getUint16(end + 10, true);
  let offset = data.getUint32(end + 16, true);
  if (count > 10001 || count === 0xffff || offset === 0xffffffff) throw new Error('This ZIP archive is too large for the current importer.');
  const inventory = new Map<string, number>();
  let total = 0;
  for (let index = 0; index < count; index++) {
    if (offset + 46 > end || data.getUint32(offset, true) !== 0x02014b50) throw new Error('The ZIP directory is damaged.');
    const flags = data.getUint16(offset + 8, true);
    const compression = data.getUint16(offset + 10, true);
    const length = data.getUint32(offset + 24, true);
    const nameLength = data.getUint16(offset + 28, true);
    const extraLength = data.getUint16(offset + 30, true);
    const commentLength = data.getUint16(offset + 32, true);
    if (offset + 46 + nameLength + extraLength + commentLength > end) throw new Error('The ZIP directory is incomplete.');
    const name = strFromU8(bytes.subarray(offset + 46, offset + 46 + nameLength));
    if (flags & 1 || ![0, 8].includes(compression)) throw new Error('Encrypted or unsupported ZIP files cannot be restored.');
    if (name !== 'manifest.json' && !/^originals\/[a-zA-Z0-9_-]{1,100}\.(jpg|png|webp|gif|img|mp4|webm|mov)$/.test(name)) throw new Error('This is not a Mewseum archive.');
    if (inventory.has(name)) throw new Error('The backup contains a repeated file entry.');
    const limit = name === 'manifest.json' ? MAX_MANIFEST_BYTES : /\.(mp4|webm|mov)$/.test(name) ? MAX_VIDEO_BYTES : MAX_PHOTO_BYTES;
    if (length > limit) throw new Error('A file in this backup exceeds the safe import limit.');
    total += length;
    if (total > MAX_ARCHIVE_BYTES) throw new Error('The expanded backup exceeds 512 MB.');
    inventory.set(name, length);
    offset += 46 + nameLength + extraLength + commentLength;
  }
  if (!inventory.has('manifest.json')) throw new Error('The Mewseum backup manifest is missing.');
  return inventory;
}

function safeSource(value: unknown): string | undefined {
  if (typeof value !== 'string' || !value) return;
  try { const url = new URL(value); return ['http:', 'https:'].includes(url.protocol) ? url.toString().slice(0, 2048) : undefined; } catch { return; }
}

export interface RestoreResult { imported: number; duplicates: number; cats: number; collections: number }

/** Additive, checksum-verified recovery. Existing local decisions are never overwritten. */
export async function restoreArchive(blob: Blob, options: { onProgress?: (complete: number, total: number) => void } = {}): Promise<RestoreResult> {
  if (blob.size > MAX_ARCHIVE_BYTES) throw new Error('Choose a Mewseum backup smaller than 512 MB.');
  const bytes = new Uint8Array(await blob.arrayBuffer());
  const inventory = inspectArchive(bytes);
  const files = await new Promise<Unzipped>((resolve, reject) => unzip(bytes, {
    filter: (file) => inventory.get(file.name) === file.originalSize,
  }, (error, output) => error ? reject(new Error('This ZIP backup could not be read.')) : resolve(output)));
  let parsed: Record<string, unknown>;
  try { parsed = record(JSON.parse(strFromU8(files['manifest.json']))); } catch { throw new Error('The backup manifest is damaged.'); }
  if (parsed.format !== 'mewseum-archive' || parsed.version !== 1 || !Array.isArray(parsed.photos) || !Array.isArray(parsed.cats) || !Array.isArray(parsed.collections)) throw new Error('This backup format is not supported.');
  if (parsed.photos.length > 10000 || parsed.cats.length > 1000 || parsed.collections.length > 1000) throw new Error('This backup contains too many records.');
  const prepared: PhotoRecord[] = [];
  const seenIds = new Set<string>();
  const knownCatIds = new Set<string>();
  const cats: CatProfile[] = parsed.cats.map((raw) => {
    const item = record(raw);
    if (!validId(item.id) || knownCatIds.has(item.id) || !string(item.name, 100).trim()) throw new Error('The backup contains an invalid cat profile.');
    knownCatIds.add(item.id);
    return { id: item.id, name: string(item.name, 100), nickname: string(item.nickname, 100), aliases: stringList(item.aliases, 15), note: string(item.note, 2000), coverPhotoId: validId(item.coverPhotoId) ? item.coverPhotoId : undefined, createdAt: date(item.createdAt), updatedAt: date(item.updatedAt) };
  });
  for (let index = 0; index < parsed.photos.length; index++) {
    const item = record(parsed.photos[index]);
    if (!validId(item.id) || seenIds.has(item.id) || typeof item.hash !== 'string' || !/^[0-9a-f]{64}$/.test(item.hash)) throw new Error('The backup contains an invalid picture record.');
    seenIds.add(item.id);
    const path = string(item.originalPath, 200);
    const originalBytes = files[path];
    if (!originalBytes || inventory.get(path) !== originalBytes.length) throw new Error(`The original for ${string(item.fileName, 255, 'a picture')} is missing.`);
    const original = new Blob([new Uint8Array(originalBytes).buffer], { type: string(item.mimeType, 100) });
    if (await sha256(original) !== item.hash) throw new Error(`The original for ${string(item.fileName, 255, 'a picture')} failed its integrity check. Nothing was imported.`);
    const media = await prepareMedia(original, string(item.fileName, 255, 'file'));
    if (item.mediaType !== undefined && item.mediaType !== media.mediaType) throw new Error('The backup contains mismatched media metadata.');
    if (item.duration !== undefined && (typeof item.duration !== 'number' || !Number.isFinite(item.duration) || item.duration <= 0)) throw new Error('The backup contains an invalid video duration.');
    let analysis: AnalysisObservation | undefined;
    if (item.analysis && typeof item.analysis === 'object') {
      const observation = record(item.analysis);
      analysis = { model: string(observation.model, 200), version: string(observation.version, 100), analysedAt: date(observation.analysedAt), description: string(observation.description, 4000), tags: cleanTags(stringList(observation.tags, 50)), source: observation.source === 'device' ? 'device' : 'cloud' };
    }
    prepared.push({
      id: item.id, fileName: string(item.fileName, 255, 'file'), mimeType: media.mimeType,
      mediaType: media.mediaType, duration: media.mediaType === 'video' ? media.duration ?? item.duration as number | undefined : undefined,
      byteSize: original.size, width: media.width, height: media.height, hash: item.hash,
      original: original.slice(0, original.size, media.mimeType), preview: media.preview,
      importedAt: date(item.importedAt), capturedAt: item.capturedAt ? date(item.capturedAt) : undefined,
      updatedAt: date(item.updatedAt), caption: string(item.caption, 4000), catIds: stringList(item.catIds).filter((id) => knownCatIds.has(id)),
      tags: cleanTags(stringList(item.tags, 50)), suggestedTags: cleanTags(stringList(item.suggestedTags, 50)), rejectedTags: cleanTags(stringList(item.rejectedTags, 50)),
      ocrText: string(item.ocrText, 15000), sourceUrl: safeSource(item.sourceUrl), favorite: item.favorite === true,
      storageStatus: 'local', analysisStatus: analysis ? 'complete' : 'idle', analysis, isDemo: false,
    });
    options.onProgress?.(index + 1, parsed.photos.length);
  }
  const seenCollections = new Set<string>();
  const collections: CollectionRecord[] = parsed.collections.map((raw) => {
    const item = record(raw);
    if (!validId(item.id) || seenCollections.has(item.id) || !string(item.name, 100).trim()) throw new Error('The backup contains an invalid collection.');
    seenCollections.add(item.id);
    const rule = item.rule ? record(item.rule) : undefined;
    return { id: item.id, name: string(item.name, 100), description: string(item.description, 2000), photoIds: stringList(item.photoIds).filter((id) => seenIds.has(id)), excludedPhotoIds: stringList(item.excludedPhotoIds).filter((id) => seenIds.has(id)), color: string(item.color, 30), createdAt: date(item.createdAt), updatedAt: date(item.updatedAt), rule: rule ? { catIds: stringList(rule.catIds).filter((id) => knownCatIds.has(id)), tags: cleanTags(stringList(rule.tags, 50)), favoritesOnly: rule.favoritesOnly === true } : undefined };
  });
  // All bytes and records are checked before a single write transaction begins.
  const db = await getDatabase();
  const tx = db.transaction(['photos', 'cats', 'collections'], 'readwrite');
  const result: RestoreResult = { imported: 0, duplicates: 0, cats: 0, collections: 0 };
  const idMap = new Map<string, string>();
  for (const photo of prepared) {
    const duplicate = await tx.objectStore('photos').index('by-hash').get(photo.hash);
    if (duplicate) { idMap.set(photo.id, duplicate.id); result.duplicates++; continue; }
    const id = await tx.objectStore('photos').getKey(photo.id) ? crypto.randomUUID() : photo.id;
    idMap.set(photo.id, id);
    await tx.objectStore('photos').add({ ...photo, id });
    result.imported++;
  }
  for (const cat of cats) {
    if (!await tx.objectStore('cats').getKey(cat.id)) {
      await tx.objectStore('cats').add({ ...cat, coverPhotoId: cat.coverPhotoId ? idMap.get(cat.coverPhotoId) : undefined });
      result.cats++;
    }
  }
  for (const collection of collections) {
    if (!await tx.objectStore('collections').getKey(collection.id)) {
      await tx.objectStore('collections').add({ ...collection, photoIds: [...new Set(collection.photoIds.map((id) => idMap.get(id)).filter((id): id is string => Boolean(id)))], excludedPhotoIds: [...new Set(collection.excludedPhotoIds.map((id) => idMap.get(id)).filter((id): id is string => Boolean(id)))] });
      result.collections++;
    }
  }
  await tx.done;
  notifyLibraryChange();
  return result;
}
