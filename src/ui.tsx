import { useEffect, useRef, useState } from 'react';
import { cx } from '@/utils/cx';
import type { PhotoRecord } from './types';

export const art = (name: string) => `${import.meta.env.BASE_URL}art/${name}`;
export const formatBytes = (bytes: number) => bytes >= 1024 ** 3 ? `${(bytes / 1024 ** 3).toFixed(1)} GB` : bytes < 1024 * 1024 ? `${Math.max(0, Math.round(bytes / 1024))} KB` : `${(bytes / 1024 / 1024).toFixed(1)} MB`;
export const errorMessage = (error: unknown) => error instanceof Error ? error.message : 'Something went wrong. Please try again.';
export function downloadBlob(blob: Blob, name: string) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url; link.download = name; link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 60_000);
}
export function Curator({ className }: { className?: string }) {
  return <picture className={cx('curator', className)}><source media="(prefers-reduced-motion: reduce)" srcSet={art('mimi-still.png')} /><img src={art('mimi.gif')} alt="Mimi, your little orange cat curator, blinking" width="128" height="128" /></picture>;
}
export interface GalleryPhoto {
  id: string; src: string; title: string; cat: string; tags: string[]; favorite: boolean; sample: boolean; alt: string; record?: PhotoRecord;
}
export const samplePhotos: GalleryPhoto[] = [
  { id: 'sample-biscuit-window', src: art('biscuit-1.webp'), title: 'Window watching', cat: 'Biscuit', tags: ['portrait', 'window', 'orange', 'sunlight'], favorite: false, sample: true, alt: 'An orange-and-white cat looking toward a sunlit window' },
  { id: 'sample-miso-basket', src: art('miso-2.webp'), title: 'Perfectly tucked in', cat: 'Miso', tags: ['sleeping', 'basket', 'curled', 'tabby'], favorite: false, sample: true, alt: 'A tabby cat curled asleep in a woven basket' },
  { id: 'sample-biscuit-loaf', src: art('biscuit-2.webp'), title: 'A very good loaf', cat: 'Biscuit', tags: ['loaf', 'sleepy', 'cream', 'orange'], favorite: false, sample: true, alt: 'An orange-and-white cat loafing on a cream quilt' },
  { id: 'sample-miso-portrait', src: art('miso-1.webp'), title: 'The little observer', cat: 'Miso', tags: ['portrait', 'tabby', 'green eyes', 'cushion'], favorite: false, sample: true, alt: 'A green-eyed tabby cat sitting on a sage cushion' },
  { id: 'sample-biscuit-toy', src: art('biscuit-3.webp'), title: 'Important mouse business', cat: 'Biscuit', tags: ['play', 'red toy', 'mouse', 'orange'], favorite: false, sample: true, alt: 'An orange-and-white cat playing with a red knitted mouse toy' },
  { id: 'sample-miso-box', src: art('miso-3.webp'), title: 'A home within a home', cat: 'Miso', tags: ['box', 'sitting', 'tabby', 'cardboard'], favorite: false, sample: true, alt: 'A tabby cat sitting proudly in an open cardboard box' },
];
export function usePhotoUrls(photos: PhotoRecord[]) {
  const cache = useRef(new Map<string, { hash: string; url: string }>());
  const [urls, setUrls] = useState<Record<string, string>>({});
  useEffect(() => {
    let changed = false;
    const ids = new Set(photos.map(photo => photo.id));
    for (const [id, entry] of cache.current) {
      if (!ids.has(id)) { URL.revokeObjectURL(entry.url); cache.current.delete(id); changed = true; }
    }
    for (const photo of photos) {
      const current = cache.current.get(photo.id);
      if (!current || current.hash !== photo.hash) {
        if (current) URL.revokeObjectURL(current.url);
        cache.current.set(photo.id, { hash: photo.hash, url: URL.createObjectURL(photo.preview) });
        changed = true;
      }
    }
    if (changed) setUrls(Object.fromEntries([...cache.current].map(([id, entry]) => [id, entry.url])));
  }, [photos]);
  useEffect(() => () => { for (const entry of cache.current.values()) URL.revokeObjectURL(entry.url); cache.current.clear(); }, []);
  return urls;
}
