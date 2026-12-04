import 'fake-indexeddb/auto';
import { IDBFactory } from 'fake-indexeddb';
import { beforeEach, test, type TestContext } from 'node:test';
import assert from 'node:assert/strict';
import { unzipSync, zipSync, strFromU8, strToU8 } from 'fflate';
import { closeDatabase, getDatabase } from '../../src/lib/db';
import { importFiles, loadLibrary, updatePhoto, createCat, createCollection } from '../../src/lib/library';
import { exportArchive, inspectArchive, restoreArchive } from '../../src/lib/archive';
import { inspectMedia, MAX_PHOTO_BYTES, MAX_VIDEO_BYTES, prepareMedia, sha256, sniffVideoType } from '../../src/lib/images';

function bmff(brand: string, compatible = brand): Uint8Array {
  const bytes = new Uint8Array(24);
  new DataView(bytes.buffer).setUint32(0, bytes.length);
  bytes.set(new TextEncoder().encode('ftyp'), 4);
  bytes.set(new TextEncoder().encode(brand), 8);
  bytes.set(new TextEncoder().encode(compatible), 16);
  bytes.set(new TextEncoder().encode(compatible), 20);
  return bytes;
}

function ebml(docType: string): Uint8Array {
  return Uint8Array.from([0x1a, 0x45, 0xdf, 0xa3, 0x80 | (3 + docType.length), 0x42, 0x82, 0x80 | docType.length, ...new TextEncoder().encode(docType)]);
}

const MP4 = bmff('isom', 'mp42');
const MOV = bmff('qt  ');
const WEBM = ebml('webm');
const mp4File = () => new File([MP4], 'cat.mp4', { type: 'video/mp4' });

beforeEach(async () => {
  await closeDatabase();
  globalThis.indexedDB = new IDBFactory();
});

/** This mocks the browser decoder, not codec compatibility or real playback. */
function installVideoDecoder(t: TestContext, options: { fail?: boolean; duration?: number; width?: number; height?: number } = {}) {
  const state = {
    fail: options.fail ?? false,
    urlsCreated: 0,
    urlsRevoked: [] as string[],
    plays: 0,
    pauses: 0,
    videos: [] as FakeVideo[],
    posters: [] as { width: number; height: number; type: string; time: number }[],
  };

  class FakeVideo extends EventTarget {
    src = '';
    preload = '';
    muted = false;
    playsInline = false;
    readyState = 0;
    videoWidth = options.width ?? 1920;
    videoHeight = options.height ?? 1080;
    duration = options.duration ?? 3.25;
    seeking = false;
    error: { code: number } | null = null;
    time = 0;
    get currentTime() { return this.time; }
    set currentTime(value: number) {
      this.seeking = true;
      this.time = value;
      queueMicrotask(() => {
        this.readyState = 2;
        this.seeking = false;
        this.dispatchEvent(new Event('seeked'));
      });
    }
    load() {
      if (!this.src) { this.readyState = 0; return; }
      queueMicrotask(() => {
        if (state.fail) {
          this.error = { code: 4 };
          this.dispatchEvent(new Event('error'));
        } else {
          this.readyState = 1;
          this.dispatchEvent(new Event('loadedmetadata'));
        }
      });
    }
    play() { state.plays++; return Promise.resolve(); }
    pause() { state.pauses++; }
    removeAttribute(name: string) { if (name === 'src') this.src = ''; }
  }

  const previousDocument = Object.getOwnPropertyDescriptor(globalThis, 'document');
  Object.defineProperty(globalThis, 'document', {
    configurable: true,
    value: {
      createElement(tag: string) {
        if (tag === 'video') {
          const video = new FakeVideo();
          state.videos.push(video);
          return video;
        }
        assert.equal(tag, 'canvas');
        let drawn: FakeVideo | undefined;
        return {
          width: 0,
          height: 0,
          getContext: () => ({ drawImage: (source: FakeVideo) => { drawn = source; } }),
          toBlob(callback: (blob: Blob) => void, type: string) {
            assert.ok(drawn);
            state.posters.push({ width: this.width, height: this.height, type, time: drawn.currentTime });
            callback(new Blob([new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0, 0, 0, 0, 0, 0, 0, 0])], { type }));
          },
        };
      },
    },
  });
  t.after(() => {
    if (previousDocument) Object.defineProperty(globalThis, 'document', previousDocument);
    else Reflect.deleteProperty(globalThis, 'document');
  });
  t.mock.method(URL, 'createObjectURL', () => `blob:mock-video-${++state.urlsCreated}`);
  t.mock.method(URL, 'revokeObjectURL', (url: string) => { state.urlsRevoked.push(url); });
  return state;
}

test('video signatures distinguish MP4, QuickTime and WebM from HEIC and Matroska', async () => {
  assert.equal(sniffVideoType(MP4), 'video/mp4');
  assert.equal(sniffVideoType(MOV), 'video/quicktime');
  assert.equal(sniffVideoType(WEBM), 'video/webm');
  assert.equal(sniffVideoType(ebml('matroska')), undefined);
  assert.equal(sniffVideoType(bmff('heic', 'isom')), undefined);
  assert.equal(sniffVideoType(new Uint8Array(24), 'pretend.mp4'), undefined);
  assert.equal((await inspectMedia(new File([MOV], 'camera.mov', { type: '' }))).mimeType, 'video/quicktime');
  await assert.rejects(inspectMedia(new File([MP4], 'fake.jpg', { type: 'image/jpeg' })), /do not match/);
});

test('photos and videos have separate byte limits before decoding', async () => {
  const video = mp4File();
  Object.defineProperty(video, 'size', { value: MAX_VIDEO_BYTES, configurable: true });
  assert.equal((await inspectMedia(video, video.name)).mediaType, 'video');
  Object.defineProperty(video, 'size', { value: MAX_VIDEO_BYTES + 1 });
  await assert.rejects(inspectMedia(video, video.name), /100 MB/);
  const png = Uint8Array.from([137, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 0]);
  const image = new File([png], 'cat.png', { type: 'image/png' });
  Object.defineProperty(image, 'size', { value: MAX_PHOTO_BYTES + 1 });
  await assert.rejects(inspectMedia(image, image.name), /20 MB/);
});

test('mocked browser video import preserves originals and makes a paused JPEG poster', async (t) => {
  const decoder = installVideoDecoder(t);
  const result = await importFiles([
    mp4File(),
    new File([MOV], 'cat.mov', { type: 'video/quicktime' }),
    new File([WEBM], 'cat.webm', { type: 'video/webm' }),
  ]);
  assert.deepEqual(result.errors, []);
  assert.equal(result.imported.length, 3);
  const video = result.imported[0];
  assert.equal(video.mediaType, 'video');
  assert.equal(video.duration, 3.25);
  assert.equal(video.width, 1920);
  assert.equal(video.height, 1080);
  assert.equal(video.preview.type, 'image/jpeg');
  assert.deepEqual(new Uint8Array(await video.original.arrayBuffer()), MP4);
  assert.equal(video.hash, await sha256(mp4File()));
  assert.deepEqual(video.tags, []);
  assert.deepEqual(video.catIds, []);
  assert.equal(video.capturedAt, undefined);
  assert.deepEqual(decoder.posters[0], { width: 1280, height: 720, type: 'image/jpeg', time: 0.1 });
  assert.equal(decoder.plays, 0);
  assert.equal(decoder.pauses, 3);
  assert.equal(decoder.urlsRevoked.length, 3);
  assert.ok(decoder.videos.every((item) => item.src === '' && item.muted && item.playsInline));
  await closeDatabase();
  assert.equal((await loadLibrary()).photos.find((item) => item.id === video.id)?.duration, 3.25);
});

test('a video duplicate keeps edits and skips another browser decode', async (t) => {
  const decoder = installVideoDecoder(t);
  const first = (await importFiles([mp4File()])).imported[0];
  await updatePhoto(first.id, { caption: 'My caption', favorite: true, tags: ['pouncing'] });
  decoder.fail = true;
  const result = await importFiles([new File([MP4], 'renamed.mp4', { type: 'video/mp4' })]);
  assert.equal(result.duplicates.length, 1);
  assert.deepEqual(result.errors, []);
  assert.equal(result.duplicates[0].caption, 'My caption');
  assert.deepEqual(result.duplicates[0].tags, ['pouncing']);
  assert.equal(result.duplicates[0].favorite, true);
  assert.equal(decoder.videos.length, 1);
});

test('a mocked codec failure reports a useful error, frees URLs, and stores nothing', async (t) => {
  const decoder = installVideoDecoder(t, { fail: true });
  const result = await importFiles([mp4File()]);
  assert.equal(result.imported.length, 0);
  assert.match(result.errors[0].message, /H.264/);
  assert.equal((await loadLibrary()).photos.length, 0);
  assert.equal(decoder.urlsRevoked.length, 1);
  assert.equal(decoder.plays, 0);
});

test('a missing container duration is not invented and short clips seek within their duration', async (t) => {
  const decoder = installVideoDecoder(t, { duration: Infinity });
  const unknown = await prepareMedia(mp4File(), 'cat.mp4');
  assert.equal(unknown.duration, undefined);
  assert.equal(decoder.posters.length, 1);
});

test('very short videos seek before their end', async (t) => {
  const decoder = installVideoDecoder(t, { duration: 0.04 });
  const prepared = await prepareMedia(mp4File(), 'cat.mp4');
  assert.equal(prepared.duration, 0.04);
  assert.equal(decoder.posters[0].time, 0.02);
});

test('video archives restore original bytes, duration, tags, cat assignments and collections', async (t) => {
  installVideoDecoder(t);
  const video = (await importFiles([mp4File()])).imported[0];
  const cat = await createCat({ name: 'Mochi', coverPhotoId: video.id });
  await updatePhoto(video.id, { catIds: [cat.id], caption: 'The afternoon zoomies', tags: ['zoomies'] });
  const collection = await createCollection({ name: 'Tiny movies', photoIds: [video.id] });
  const archive = await exportArchive();
  const contents = unzipSync(new Uint8Array(await archive.arrayBuffer()));
  const manifest = JSON.parse(strFromU8(contents['manifest.json']));
  assert.match(manifest.photos[0].originalPath, /\.mp4$/);
  assert.equal(manifest.photos[0].mediaType, 'video');
  assert.equal(manifest.photos[0].duration, 3.25);
  const db = await getDatabase();
  await Promise.all([db.clear('photos'), db.clear('cats'), db.clear('collections')]);
  assert.deepEqual(await restoreArchive(archive), { imported: 1, duplicates: 0, cats: 1, collections: 1 });
  const restored = await loadLibrary();
  assert.deepEqual(new Uint8Array(await restored.photos[0].original.arrayBuffer()), MP4);
  assert.equal(restored.photos[0].duration, 3.25);
  assert.equal(restored.photos[0].mediaType, 'video');
  assert.equal(restored.photos[0].preview.type, 'image/jpeg');
  assert.deepEqual(restored.photos[0].catIds, [cat.id]);
  assert.deepEqual(restored.photos[0].tags, ['zoomies']);
  assert.equal(restored.collections[0].id, collection.id);
  assert.deepEqual(restored.collections[0].photoIds, [video.id]);
});

test('video archive corruption is rejected before decoding or writing', async (t) => {
  const decoder = installVideoDecoder(t);
  await importFiles([mp4File()]);
  const contents = unzipSync(new Uint8Array(await (await exportArchive()).arrayBuffer()));
  const manifest = JSON.parse(strFromU8(contents['manifest.json']));
  contents[manifest.photos[0].originalPath][20] ^= 1;
  await (await getDatabase()).clear('photos');
  await assert.rejects(restoreArchive(new Blob([zipSync(contents)])), /integrity check/);
  assert.equal((await loadLibrary()).photos.length, 0);
  assert.equal(decoder.videos.length, 1);
});

test('archive preflight applies the larger limit only to video entries', () => {
  function withDeclaredSize(path: string, size: number): Uint8Array {
    const bytes = zipSync({ 'manifest.json': strToU8('{}'), [path]: MP4 });
    const data = new DataView(bytes.buffer);
    for (let index = 0; index < bytes.length - 46; index++) {
      if (data.getUint32(index, true) === 0x02014b50) {
        const name = strFromU8(bytes.subarray(index + 46, index + 46 + data.getUint16(index + 28, true)));
        if (name === path) { data.setUint32(index + 24, size, true); return bytes; }
      }
    }
    throw new Error('Missing ZIP entry');
  }
  assert.equal(inspectArchive(withDeclaredSize('originals/clip.mp4', MAX_PHOTO_BYTES + 1)).get('originals/clip.mp4'), MAX_PHOTO_BYTES + 1);
  assert.throws(() => inspectArchive(withDeclaredSize('originals/clip.mp4', MAX_VIDEO_BYTES + 1)), /safe import limit/);
  assert.throws(() => inspectArchive(withDeclaredSize('originals/image.jpg', MAX_PHOTO_BYTES + 1)), /safe import limit/);
});
