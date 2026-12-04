import { openDB, type DBSchema, type IDBPDatabase } from 'idb';
import type { CatProfile, CollectionRecord, PhotoRecord } from '../types';

export const DATABASE_NAME = 'mewseum-library';
export const LIBRARY_CHANGE_EVENT = 'mewseum:library-change';

interface MewseumDatabase extends DBSchema {
  photos: { key: string; value: PhotoRecord; indexes: { 'by-hash': string } };
  cats: { key: string; value: CatProfile };
  collections: { key: string; value: CollectionRecord };
  settings: { key: string; value: { key: string; value: unknown } };
}

let connection: Promise<IDBPDatabase<MewseumDatabase>> | undefined;

export function getDatabase() {
  if (typeof indexedDB === 'undefined') {
    return Promise.reject(new Error('This browser cannot store your archive. Please use a browser with IndexedDB enabled.'));
  }
  connection ??= openDB<MewseumDatabase>(DATABASE_NAME, 1, {
    upgrade(db) {
      const photos = db.createObjectStore('photos', { keyPath: 'id' });
      photos.createIndex('by-hash', 'hash', { unique: true });
      db.createObjectStore('cats', { keyPath: 'id' });
      db.createObjectStore('collections', { keyPath: 'id' });
      db.createObjectStore('settings', { keyPath: 'key' });
    },
    blocking() { void connection?.then((db) => db.close()); connection = undefined; },
    terminated() { connection = undefined; },
  }).catch((error: unknown) => { connection = undefined; throw error; });
  return connection;
}

export function notifyLibraryChange() {
  if (typeof window !== 'undefined') window.dispatchEvent(new Event(LIBRARY_CHANGE_EVENT));
}

export async function closeDatabase() {
  const current = connection;
  connection = undefined;
  if (current) (await current).close();
}

export async function getPreference<T>(key: string): Promise<T | undefined> {
  return (await (await getDatabase()).get('settings', key))?.value as T | undefined;
}

export async function setPreference<T>(key: string, value: T) {
  await (await getDatabase()).put('settings', { key, value });
}

export async function deletePreference(key: string) {
  await (await getDatabase()).delete('settings', key);
}
