import { test } from 'node:test';
import assert from 'node:assert/strict';
import type { CatProfile, PhotoRecord } from '../../src/types';
import { collectionPhotos, curateExhibition, searchPhotos, visibleTags } from '../../src/lib/search';

const cats: CatProfile[] = [
  { id: 'biscuit', name: 'Biscuit', aliases: ['Bisku'], note: '', createdAt: '', updatedAt: '' },
  { id: 'miso', name: 'Miso', aliases: [], note: '', createdAt: '', updatedAt: '' },
];
const picture = (id: string, patch: Partial<PhotoRecord>): PhotoRecord => ({
  id, fileName: `${id}.jpg`, mimeType: 'image/jpeg', byteSize: 1, width: 1, height: 1, hash: id,
  original: new Blob(['x']), preview: new Blob(['x']), importedAt: '2026-12-04T12:00:00Z', updatedAt: '2026-12-04T12:00:00Z',
  caption: '', catIds: [], tags: [], suggestedTags: [], rejectedTags: [], favorite: false,
  storageStatus: 'local', analysisStatus: 'idle', ...patch,
});
const photos = [
  picture('red-toy', { catIds: ['biscuit'], tags: ['sleeping', 'red toy'], capturedAt: '2025-12-01T12:00:00Z', favorite: true }),
  picture('same-toy', { catIds: ['miso'], tags: ['sleeping', 'red toy'], capturedAt: '2025-12-01T12:00:00Z' }),
  picture('both', { catIds: ['biscuit', 'miso'], tags: ['basket'], caption: 'Together at the window' }),
  picture('meme', { tags: ['meme'], ocrText: 'This meeting could have been a nap', sourceUrl: 'https://example.com/cafe' }),
  picture('rejected', { catIds: ['biscuit'], suggestedTags: ['box'], rejectedTags: ['box'] }),
];

test('identity, date and scene tokens combine without returning another cat', () => {
  assert.deepEqual(searchPhotos(photos, cats, 'Bisku asleep with the red toy December 2025').map((photo) => photo.id), ['red-toy']);
  assert.deepEqual(searchPhotos(photos, cats, 'Biscuit and Miso').map((photo) => photo.id), ['both']);
});

test('OCR can retrieve a meme and rejected tags do not enter results', () => {
  assert.deepEqual(searchPhotos(photos, cats, 'meeting').map((photo) => photo.id), ['meme']);
  assert.deepEqual(searchPhotos(photos, cats, 'box'), []);
  assert.deepEqual(visibleTags(photos[4]), []);
});

test('date search uses capture date when present and exposes no invented visual matches', () => {
  assert.equal(searchPhotos(photos, cats, 'December 2025').length, 2);
  assert.deepEqual(searchPhotos(photos, cats, 'purple dinosaur'), []);
  assert.deepEqual(searchPhotos(photos, cats, 'favorites').map((photo) => photo.id), ['red-toy']);
});

test('a smart collection honours permanent exclusions and manual inclusions', () => {
  const collection = { id: 'one', name: 'Biscuit', description: '', createdAt: '', updatedAt: '', photoIds: ['meme'], excludedPhotoIds: ['red-toy'], rule: { catIds: ['biscuit'] } };
  assert.deepEqual(collectionPhotos(collection, photos).map((photo) => photo.id), ['both', 'meme', 'rejected']);
});

test('curation returns finite unique pictures and respects recently shown penalties', () => {
  const exhibition = curateExhibition(photos, 3, ['red-toy']);
  assert.equal(exhibition.length, 3);
  assert.equal(new Set(exhibition.map((photo) => photo.id)).size, 3);
  assert.notEqual(exhibition[0].id, 'red-toy');
});
