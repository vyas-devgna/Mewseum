export const MAX_PHOTO_BYTES = 20 * 1024 * 1024;
export const MAX_VIDEO_BYTES = 100 * 1024 * 1024;
export const MAX_IMPORT_FILES = 100;
const MAX_PIXELS = 50_000_000;
const HEADER_BYTES = 64 * 1024;

export interface PreparedImage {
  mimeType: string;
  width: number;
  height: number;
  preview: Blob;
  capturedAt?: string;
}

export interface PreparedMedia extends PreparedImage {
  mediaType: 'image' | 'video';
  /** Seconds. Omitted when the container does not expose a finite duration. */
  duration?: number;
}

export interface MediaFileType {
  mediaType: 'image' | 'video';
  mimeType: string;
}

export async function sha256(blob: Blob): Promise<string> {
  if (!globalThis.crypto?.subtle) throw new Error('Secure storage requires HTTPS. Please open the secure app address.');
  const digest = await crypto.subtle.digest('SHA-256', await blob.arrayBuffer());
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, '0')).join('');
}

export function sniffImageType(bytes: Uint8Array): string | undefined {
  if (bytes.length < 12) return undefined;
  if (bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) return 'image/jpeg';
  if ([137, 80, 78, 71, 13, 10, 26, 10].every((value, index) => bytes[index] === value)) return 'image/png';
  const ascii = (start: number, length: number) => String.fromCharCode(...bytes.slice(start, start + length));
  if (ascii(0, 6) === 'GIF87a' || ascii(0, 6) === 'GIF89a') return 'image/gif';
  if (ascii(0, 4) === 'RIFF' && ascii(8, 4) === 'WEBP') return 'image/webp';
  return undefined;
}

function ascii(bytes: Uint8Array, start: number, length: number): string {
  return String.fromCharCode(...bytes.subarray(start, start + length));
}

function ebmlInteger(bytes: Uint8Array, offset: number, stripMarker: boolean): { value: number; length: number } | undefined {
  const first = bytes[offset];
  if (!first) return;
  let marker = 0x80;
  let length = 1;
  while (!(first & marker) && length < 8) { marker >>= 1; length++; }
  if (offset + length > bytes.length) return;
  let value = stripMarker ? first & (marker - 1) : first;
  for (let index = 1; index < length; index++) value = value * 256 + bytes[offset + index];
  if (!Number.isSafeInteger(value)) return;
  return { value, length };
}

/** Container recognition only; successful browser decoding is required next. */
export function sniffVideoType(bytes: Uint8Array, fileName = '', declaredType = ''): string | undefined {
  if (bytes.length < 12) return;
  const data = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  if (data.getUint32(0) === 0x1a45dfa3) {
    // EBML also contains Matroska. Accept the actual WebM DocType, not just
    // the shared four-byte EBML signature or a convenient filename.
    const header = ebmlInteger(bytes, 4, true);
    if (!header) return;
    const end = 4 + header.length + header.value;
    if (end > bytes.length) return;
    let offset = 4 + header.length;
    while (offset < end) {
      const id = ebmlInteger(bytes, offset, false);
      if (!id) return;
      const size = ebmlInteger(bytes, offset + id.length, true);
      if (!size) return;
      const start = offset + id.length + size.length;
      if (start + size.value > end) return;
      if (id.value === 0x4282) return size.value === 4 && ascii(bytes, start, 4) === 'webm' ? 'video/webm' : undefined;
      offset = start + size.value;
    }
    return;
  }
  let offset = 0;
  for (let count = 0; count < 32 && offset + 8 <= bytes.length; count++) {
    const size = data.getUint32(offset);
    const atom = ascii(bytes, offset + 4, 4);
    if (atom === 'ftyp') {
      if (size < 16 || offset + size > bytes.length) return;
      const brands = [ascii(bytes, offset + 8, 4)];
      for (let position = offset + 16; position + 4 <= offset + size; position += 4) brands.push(ascii(bytes, position, 4));
      // HEIF/AVIF can share ISO-BMFF brands but are not video containers.
      if (brands.some((brand) => /^(hei[cfxm]|hev[cx]|mif1|msf1|avif|avis)$/.test(brand))) return;
      if (brands.includes('qt  ')) return 'video/quicktime';
      if (brands.some((brand) => /^(isom|iso[2-9]|mp4[12]|avc1|hvc1|hev1|M4V |M4VH|M4VP|MSNV|dash|cmfc|cmfs)$/.test(brand))) return 'video/mp4';
      return;
    }
    if (size < 8 || offset + size > bytes.length) break;
    offset += size;
  }
  // Older QuickTime files may begin with an atom instead of an ftyp box.
  // Require both a plausible atom header and an explicit MOV type/name.
  const firstSize = data.getUint32(0);
  const movHint = /\.mov$/i.test(fileName) || /^(video\/(quicktime|x-quicktime|mov))$/i.test(declaredType);
  if (movHint && (firstSize === 0 || firstSize === 1 || firstSize >= 8) && ['moov', 'mdat', 'wide', 'free'].includes(ascii(bytes, 4, 4))) return 'video/quicktime';
  return;
}

function canonicalMime(value: string): string {
  const mime = value.split(';')[0].trim().toLowerCase();
  const aliases: Record<string, string> = {
    'image/jpg': 'image/jpeg', 'image/pjpeg': 'image/jpeg',
    'video/x-m4v': 'video/mp4', 'video/mov': 'video/quicktime', 'video/x-quicktime': 'video/quicktime',
  };
  return aliases[mime] ?? mime;
}

/** Cheap header and size validation, before hashing or allocating a decoder. */
export async function inspectMedia(blob: Blob, fileName = 'file'): Promise<MediaFileType> {
  if (!blob.size) throw new Error('This file is empty.');
  if (blob.size > MAX_VIDEO_BYTES) throw new Error('Choose a video of 100 MB or less, or a photo of 20 MB or less.');
  const bytes = new Uint8Array(await blob.slice(0, HEADER_BYTES).arrayBuffer());
  const declared = canonicalMime(blob.type);
  const imageType = sniffImageType(bytes);
  const mimeType = imageType ?? sniffVideoType(bytes, fileName, declared);
  if (!mimeType) {
    if (/\.(heic|heif)$/i.test(fileName) || /hei[cf]/i.test(declared)) {
      throw new Error('HEIC is not supported in this browser yet. Export a JPEG copy and import that instead.');
    }
    throw new Error('Choose a JPEG, PNG, WebP, GIF, MP4, WebM, or MOV file. Its contents could not be recognized.');
  }
  const mediaType = imageType ? 'image' : 'video';
  if (mediaType === 'image' && blob.size > MAX_PHOTO_BYTES) throw new Error('Please choose an image of 20 MB or less.');
  // MP4 and QuickTime share a container family and are frequently labelled
  // interchangeably by cameras; all other declared formats must agree.
  const bmffTypes = ['video/mp4', 'video/quicktime'];
  if (declared && declared !== 'application/octet-stream' && declared !== mimeType
    && !(bmffTypes.includes(declared) && bmffTypes.includes(mimeType))) {
    throw new Error('This file’s contents do not match its media type. Export a fresh copy and try again.');
  }
  return { mediaType, mimeType };
}

function exifDate(bytes: Uint8Array, tiffStart: number, end: number): string | undefined {
  try {
    const data = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
    const le = data.getUint16(tiffStart) === 0x4949;
    if (!le && data.getUint16(tiffStart) !== 0x4d4d) return;
    if (data.getUint16(tiffStart + 2, le) !== 42) return;
    const first = tiffStart + data.getUint32(tiffStart + 4, le);
    const findDate = (start: number, allowExif: boolean): string | undefined => {
      if (start < tiffStart || start + 2 > end) return;
      const count = Math.min(data.getUint16(start, le), 1024);
      let fallback: string | undefined;
      for (let index = 0; index < count; index++) {
        const entry = start + 2 + index * 12;
        if (entry + 12 > end) break;
        const tag = data.getUint16(entry, le);
        const type = data.getUint16(entry + 2, le);
        const size = data.getUint32(entry + 4, le);
        const value = data.getUint32(entry + 8, le);
        if (allowExif && tag === 0x8769) {
          const original = findDate(tiffStart + value, false);
          if (original) return original;
        }
        if ((tag === 0x9003 || tag === 0x0132) && type === 2 && size >= 19 && size <= 64) {
          const offset = tiffStart + value;
          if (offset < tiffStart || offset + 19 > end) continue;
          const raw = String.fromCharCode(...bytes.slice(offset, offset + 19));
          if (/^\d{4}:\d{2}:\d{2} \d{2}:\d{2}:\d{2}$/.test(raw)) {
            const parsed = `${raw.slice(0, 4)}-${raw.slice(5, 7)}-${raw.slice(8, 10)}T${raw.slice(11)}`;
            if (Number.isNaN(new Date(parsed).valueOf())) continue;
            if (tag === 0x9003) return parsed;
            fallback = parsed;
          }
        }
      }
      return fallback;
    };
    return findDate(first, true);
  } catch { return undefined; }
}

export function readImageMetadata(bytes: Uint8Array, mimeType: string): { width?: number; height?: number; capturedAt?: string } {
  const data = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  if (mimeType === 'image/png' && bytes.length >= 24) return { width: data.getUint32(16), height: data.getUint32(20) };
  if (mimeType === 'image/gif') return { width: data.getUint16(6, true), height: data.getUint16(8, true) };
  if (mimeType === 'image/webp' && bytes.length >= 30 && String.fromCharCode(...bytes.slice(12, 16)) === 'VP8X') {
    return { width: 1 + bytes[24] + (bytes[25] << 8) + (bytes[26] << 16), height: 1 + bytes[27] + (bytes[28] << 8) + (bytes[29] << 16) };
  }
  const result: { width?: number; height?: number; capturedAt?: string } = {};
  if (mimeType !== 'image/jpeg') return result;
  let position = 2;
  while (position + 4 < bytes.length) {
    if (bytes[position] !== 0xff) break;
    const marker = bytes[position + 1];
    if (marker === 0xda || marker === 0xd9) break;
    if (marker === 0xff) { position++; continue; }
    const length = data.getUint16(position + 2);
    if (length < 2 || position + length + 2 > bytes.length) break;
    if ([0xc0, 0xc1, 0xc2, 0xc3, 0xc5, 0xc6, 0xc7, 0xc9, 0xca, 0xcb, 0xcd, 0xce, 0xcf].includes(marker) && length >= 7) {
      result.height = data.getUint16(position + 5);
      result.width = data.getUint16(position + 7);
    }
    if (marker === 0xe1 && String.fromCharCode(...bytes.slice(position + 4, position + 10)) === 'Exif\0\0') {
      result.capturedAt = exifDate(bytes, position + 10, position + length + 2);
    }
    position += length + 2;
  }
  return result;
}

export async function prepareImage(blob: Blob, fileName = 'photo'): Promise<PreparedImage> {
  if (blob.size === 0) throw new Error('This file is empty.');
  if (blob.size > MAX_PHOTO_BYTES) throw new Error('Please choose an image smaller than 20 MB.');
  const bytes = new Uint8Array(await blob.arrayBuffer());
  const mimeType = sniffImageType(bytes);
  if (!mimeType) {
    if (/\.(heic|heif)$/i.test(fileName) || /hei[cf]/i.test(blob.type)) {
      throw new Error('HEIC is not supported in this browser yet. Export a JPEG copy and import that instead.');
    }
    throw new Error('Choose a JPEG, PNG, WebP, or GIF image. This file could not be recognized.');
  }
  const metadata = readImageMetadata(bytes, mimeType);
  if (metadata.width && metadata.height && metadata.width * metadata.height > MAX_PIXELS) {
    throw new Error('This image is too large to preview safely. Please choose a copy below 50 megapixels.');
  }
  // A non-browser execution can still preserve validated originals, used by archive verification.
  if (typeof createImageBitmap === 'undefined' && typeof document === 'undefined') {
    if (!metadata.width || !metadata.height) throw new Error('Could not read this image.');
    return { mimeType, width: metadata.width, height: metadata.height, preview: blob, capturedAt: metadata.capturedAt };
  }
  let source: CanvasImageSource;
  let width: number;
  let height: number;
  let cleanup = () => {};
  try {
    let bitmap: ImageBitmap | undefined;
    if (typeof createImageBitmap !== 'undefined') {
      try { bitmap = await createImageBitmap(blob); } catch { /* Try the image decoder below. */ }
    }
    if (bitmap) {
      const decoded = bitmap;
      source = decoded;
      width = decoded.width;
      height = decoded.height;
      cleanup = () => decoded.close();
    } else if (typeof document !== 'undefined') {
      const url = URL.createObjectURL(blob);
      const image = new Image();
      cleanup = () => URL.revokeObjectURL(url);
      image.src = url;
      await image.decode();
      source = image;
      width = image.naturalWidth;
      height = image.naturalHeight;
    } else throw new Error('No image decoder');
    if (!width || !height || width * height > MAX_PIXELS) throw new Error('Image dimensions are unsupported');
    const scale = Math.min(1, 1280 / Math.max(width, height));
    const targetWidth = Math.max(1, Math.round(width * scale));
    const targetHeight = Math.max(1, Math.round(height * scale));
    let preview: Blob;
    if (typeof OffscreenCanvas !== 'undefined') {
      const canvas = new OffscreenCanvas(targetWidth, targetHeight);
      const context = canvas.getContext('2d');
      if (!context) throw new Error('No canvas context');
      context.fillStyle = '#f7f3ec';
      context.fillRect(0, 0, targetWidth, targetHeight);
      context.drawImage(source, 0, 0, targetWidth, targetHeight);
      preview = await canvas.convertToBlob({ type: 'image/webp', quality: 0.84 });
    } else {
      const canvas = document.createElement('canvas');
      canvas.width = targetWidth;
      canvas.height = targetHeight;
      const context = canvas.getContext('2d');
      if (!context) throw new Error('No canvas context');
      context.fillStyle = '#f7f3ec';
      context.fillRect(0, 0, targetWidth, targetHeight);
      context.drawImage(source, 0, 0, targetWidth, targetHeight);
      preview = await new Promise<Blob>((resolve, reject) => canvas.toBlob((value) => value ? resolve(value) : reject(new Error('No preview')), 'image/webp', 0.84));
    }
    return { mimeType, width, height, preview, capturedAt: metadata.capturedAt };
  } catch {
    throw new Error('This image could not be decoded. Try exporting it as a new JPEG or PNG.');
  } finally { cleanup(); }
}

const VIDEO_DECODE_ERROR = 'This browser could not decode this video. Export an MP4 with H.264 video and AAC audio, or try another supported browser.';

function waitForVideo(
  video: HTMLVideoElement,
  events: string[],
  ready: () => boolean,
  start?: () => void,
): Promise<void> {
  return new Promise((resolve, reject) => {
    let settled = false;
    const finish = (error?: Error) => {
      if (settled) return;
      settled = true;
      clearTimeout(timeout);
      events.forEach((event) => video.removeEventListener(event, onReady));
      video.removeEventListener('error', onError);
      error ? reject(error) : resolve();
    };
    const onReady = () => { if (ready()) finish(); };
    const onError = () => finish(new Error(VIDEO_DECODE_ERROR));
    const timeout = setTimeout(() => finish(new Error('This video took too long to decode. Try a shorter MP4 with H.264 video.')), 20_000);
    events.forEach((event) => video.addEventListener(event, onReady));
    video.addEventListener('error', onError);
    try {
      start?.();
      if (video.error) onError();
      else onReady();
    } catch { onError(); }
  });
}

async function prepareVideo(blob: Blob, mimeType: string): Promise<PreparedMedia> {
  if (typeof document === 'undefined') throw new Error('Video import needs a browser with video playback support.');
  const video = document.createElement('video');
  const url = URL.createObjectURL(blob.slice(0, blob.size, mimeType));
  video.preload = 'auto';
  video.muted = true;
  video.playsInline = true;
  // A frame is decoded while paused. Import never starts playback or audio.
  try {
    await waitForVideo(video, ['loadedmetadata'], () => video.readyState >= 1, () => {
      video.src = url;
      video.load();
    });
    const width = video.videoWidth;
    const height = video.videoHeight;
    if (!width || !height || width * height > MAX_PIXELS || video.duration === 0) {
      throw new Error('This video has no readable picture, or its dimensions are too large. Export a smaller MP4 and try again.');
    }
    const duration = Number.isFinite(video.duration) && video.duration > 0 ? video.duration : undefined;
    // Seeking shortly into the clip gives the decoder an actual frame; using
    // metadata alone can produce a blank poster. Very short clips seek halfway.
    const frameTime = duration === undefined ? 0.1 : Math.min(0.1, duration / 2);
    await waitForVideo(video, ['seeked', 'loadeddata'], () => video.readyState >= 2 && !video.seeking, () => {
      video.currentTime = frameTime;
    });
    const scale = Math.min(1, 1280 / Math.max(width, height));
    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.round(width * scale));
    canvas.height = Math.max(1, Math.round(height * scale));
    const context = canvas.getContext('2d');
    if (!context) throw new Error('This browser could not create a video thumbnail.');
    context.drawImage(video, 0, 0, canvas.width, canvas.height);
    const preview = await new Promise<Blob>((resolve, reject) => {
      canvas.toBlob((value) => value ? resolve(value) : reject(new Error('This browser could not create a video thumbnail.')), 'image/jpeg', 0.82);
    });
    return { mediaType: 'video', mimeType, width, height, duration, preview };
  } finally {
    try {
      video.pause();
      video.removeAttribute('src');
      video.load();
    } finally { URL.revokeObjectURL(url); }
  }
}

/** Validate and prepare a photo or a paused video poster, preserving the original. */
export async function prepareMedia(blob: Blob, fileName = 'file'): Promise<PreparedMedia> {
  const type = await inspectMedia(blob, fileName);
  if (type.mediaType === 'video') return prepareVideo(blob, type.mimeType);
  return { ...await prepareImage(blob, fileName), mediaType: 'image' };
}
