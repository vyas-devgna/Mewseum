import 'fake-indexeddb/auto';
import { IDBFactory } from 'fake-indexeddb';
import { beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { unzipSync, zipSync, strFromU8, strToU8 } from 'fflate';
import { closeDatabase, getDatabase, setPreference } from '../../src/lib/db';
import { importFiles, loadLibrary, updatePhoto, createCat, createCollection, applyAnalysis, acceptSuggestedTag, rejectSuggestedTag, deleteCat, deletePhoto } from '../../src/lib/library';
import { exportArchive, restoreArchive, inspectArchive } from '../../src/lib/archive';
import { sha256 } from '../../src/lib/images';
import { collectionPhotos } from '../../src/lib/search';

const PNG = Uint8Array.from(Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGM4UhMEAAOaAZNcRv6mAAAAAElFTkSuQmCC', 'base64'));
const file = (name = 'cat.png') => new File([PNG], name, { type: 'image/png' });

beforeEach(async () => {
  await closeDatabase();
  globalThis.indexedDB = new IDBFactory();
});

test('imports originals, survives a database reopen, and does not invent tags or identities', async () => {
  const result = await importFiles([file('Biscuit sleeping.png')]);
  assert.equal(result.imported.length, 1);
  assert.deepEqual(result.errors, []);
  const original = result.imported[0];
  assert.equal(original.width, 1);
  assert.deepEqual(original.tags, []);
  assert.deepEqual(original.catIds, []);
  assert.equal(original.analysisStatus, 'idle');
  assert.equal(original.storageStatus, 'local');
  assert.equal(original.capturedAt, undefined);
  await closeDatabase();
  const saved = (await loadLibrary()).photos[0];
  assert.equal(saved.hash, await sha256(file()));
  assert.deepEqual(new Uint8Array(await saved.original.arrayBuffer()), PNG);
});

test('an exact duplicate keeps the existing original and manual decisions', async () => {
  const first = (await importFiles([file()])).imported[0];
  await updatePhoto(first.id, { favorite: true, caption: 'A memory I chose', tags: ['Loaf'] });
  const duplicate = await importFiles([file('different-name.png')]);
  assert.equal(duplicate.imported.length, 0);
  assert.equal(duplicate.duplicates[0].id, first.id);
  const photos = (await loadLibrary()).photos;
  assert.equal(photos.length, 1);
  assert.equal(photos[0].favorite, true);
  assert.equal(photos[0].caption, 'A memory I chose');
});

test('rejecting a suggestion survives later analysis and does not change backup state', async () => {
  const photo = (await importFiles([file()])).imported[0];
  await updatePhoto(photo.id, { tags: ['My special moment'], storageStatus: 'backed-up' });
  await applyAnalysis(photo.id, { tags: ['sleeping', 'box'], description: 'A cat in a box.', model: 'fixture-v1' });
  await rejectSuggestedTag(photo.id, 'box');
  await applyAnalysis(photo.id, { tags: ['box', 'loaf'], description: 'An updated observation.', model: 'fixture-v2' });
  const saved = (await loadLibrary()).photos[0];
  assert.deepEqual(saved.tags, ['my special moment']);
  assert.deepEqual(saved.rejectedTags, ['box']);
  assert.deepEqual(saved.suggestedTags, ['loaf']);
  assert.equal(saved.storageStatus, 'backed-up');
  assert.equal(saved.analysisStatus, 'complete');
});

test('concurrent tag decisions preserve every acceptance and rejection', async () => {
  const photo = (await importFiles([file()])).imported[0];
  await applyAnalysis(photo.id, { tags: ['loaf', 'sleeping', 'box'], model: 'fixture' });
  await Promise.all([
    acceptSuggestedTag(photo.id, 'loaf'),
    acceptSuggestedTag(photo.id, 'sleeping'),
    rejectSuggestedTag(photo.id, 'box'),
  ]);
  const saved = (await loadLibrary()).photos[0];
  assert.deepEqual(saved.tags.sort(), ['loaf', 'sleeping']);
  assert.deepEqual(saved.rejectedTags, ['box']);
  assert.deepEqual(saved.suggestedTags, []);
});

test('deleting a cat preserves photos and freezes collections using that identity', async () => {
  const photo = (await importFiles([file()])).imported[0];
  const cat = await createCat({ name: 'Biscuit', coverPhotoId: photo.id });
  await updatePhoto(photo.id, { catIds: [cat.id] });
  const collection = await createCollection({ name: 'Biscuit', rule: { catIds: [cat.id] } });
  await deleteCat(cat.id);
  const snapshot = await loadLibrary();
  assert.equal(snapshot.photos.length, 1);
  assert.deepEqual(snapshot.photos[0].catIds, []);
  assert.equal(snapshot.cats.length, 0);
  assert.equal(snapshot.collections[0].rule, undefined);
  assert.deepEqual(collectionPhotos(snapshot.collections[0], snapshot.photos).map((item) => item.id), [photo.id]);
  assert.equal(snapshot.collections[0].id, collection.id);
});

test('deleting an image cleans references without deleting the profile or collection', async () => {
  const photo = (await importFiles([file()])).imported[0];
  await createCat({ name: 'Biscuit', coverPhotoId: photo.id });
  await createCollection({ name: 'Favourites', photoIds: [photo.id] });
  await deletePhoto(photo.id);
  const snapshot = await loadLibrary();
  assert.equal(snapshot.photos.length, 0);
  assert.equal(snapshot.cats[0].coverPhotoId, undefined);
  assert.deepEqual(snapshot.collections[0].photoIds, []);
});

test('unsupported files report errors and are not stored', async () => {
  const result = await importFiles([
    new File(['<svg><script>alert(1)</script></svg>'], 'fake.jpg', { type: 'image/jpeg' }),
    new File(['invalid heic'], 'camera.HEIC', { type: 'image/heic' }),
  ]);
  assert.equal(result.imported.length, 0);
  assert.equal(result.errors.length, 2);
  assert.match(result.errors[1].message, /HEIC/);
  assert.equal((await loadLibrary()).photos.length, 0);
});

test('ZIP export and additive restore preserve original bytes, metadata and relationships, excluding secrets', async () => {
  const photo = (await importFiles([file()])).imported[0];
  const cat = await createCat({ name: 'Biscuit', aliases: ['Bisku'], note: 'Chief nap officer', coverPhotoId: photo.id });
  await updatePhoto(photo.id, { catIds: [cat.id], tags: ['loaf'], favorite: true, sourceUrl: 'https://example.com/source' });
  await createCollection({ name: 'Little moments', photoIds: [photo.id] });
  await setPreference('cloud-key', 'do-not-export-this');
  const backup = await exportArchive();
  const zip = unzipSync(new Uint8Array(await backup.arrayBuffer()));
  assert.equal(Object.keys(zip).length, 2);
  assert.doesNotMatch(strFromU8(zip['manifest.json']), /do-not-export-this/);
  const db = await getDatabase();
  await Promise.all([db.clear('photos'), db.clear('cats'), db.clear('collections')]);
  const restored = await restoreArchive(backup);
  assert.deepEqual(restored, { imported: 1, duplicates: 0, cats: 1, collections: 1 });
  const snapshot = await loadLibrary();
  assert.deepEqual(new Uint8Array(await snapshot.photos[0].original.arrayBuffer()), PNG);
  assert.equal(snapshot.photos[0].favorite, true);
  assert.deepEqual(snapshot.photos[0].catIds, [cat.id]);
  assert.equal(snapshot.cats[0].coverPhotoId, photo.id);
  assert.deepEqual(snapshot.collections[0].photoIds, [photo.id]);
  await updatePhoto(photo.id, { caption: 'Newer local edit' });
  assert.equal((await restoreArchive(backup)).duplicates, 1);
  assert.equal((await loadLibrary()).photos[0].caption, 'Newer local edit');
});

test('a corrupt original causes a restore to fail before writing any records', async () => {
  const photo = (await importFiles([file()])).imported[0];
  const backup = unzipSync(new Uint8Array(await (await exportArchive()).arrayBuffer()));
  const manifest = JSON.parse(strFromU8(backup['manifest.json']));
  backup[manifest.photos[0].originalPath][20] ^= 1;
  await deletePhoto(photo.id);
  await assert.rejects(restoreArchive(new Blob([zipSync(backup)])), /integrity check/);
  assert.equal((await loadLibrary()).photos.length, 0);
});

test('ZIP preflight rejects traversal entries and oversized decompressed data', () => {
  assert.throws(() => inspectArchive(zipSync({ '../originals/escape.png': PNG, 'manifest.json': strToU8('{}') })), /not a Mewseum/);
  const oversized = zipSync({ 'manifest.json': strToU8('{}') });
  const data = new DataView(oversized.buffer);
  for (let index = 0; index < oversized.length - 46; index++) {
    if (data.getUint32(index, true) === 0x02014b50) { data.setUint32(index + 24, 1024 * 1024 * 1024, true); break; }
  }
  assert.throws(() => inspectArchive(oversized), /safe import limit/);
});
