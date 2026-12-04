import type { LibrarySnapshot, PhotoRecord } from './types';
import { deletePreference, getPreference, setPreference } from './lib/db';

export interface CloudCapabilities {
  version: string;
  metadataSync: boolean;
  metadataSearch: boolean;
  originalBackup: boolean;
  videoOriginalBackup?: false;
  imageAnalysis: boolean;
  identityRecognition: false;
  semanticSearch: false;
  analysisModel: string | null;
  analysisScope?: 'single-image-or-video-poster';
  storageMode: string;
  limits: {
    originalBytes: number;
    vaultBytes: number;
    vaultOriginals: number;
    libraryBytes: number;
    libraryPhotos: number;
    metadataImageBytes?: number;
    metadataVideoBytes?: number;
    analysisImageBytes: number;
    analysesPerVaultPerDay: number;
    analysesGlobalPerDay: number;
    vaultsPerIpPerDay: number;
    vaultsGlobalPerDay: number;
    vaultsTotal: number;
  };
}

export interface CloudVault {
  vaultId: string;
  recoveryKey: string;
  revision: number;
  apiUrl: string;
  createdAt?: string;
  lastSyncedAt?: string;
}

export interface CloudAnalysis {
  suggestion: { caption: string; tags: string[]; catCount: number | null };
  model: string;
  cacheHit: boolean;
  identity: 'unknown';
}

type CloudMetadataPhoto = Omit<PhotoRecord, 'original' | 'preview'>;
export interface CloudMetadataSnapshot {
  photos: CloudMetadataPhoto[];
  cats: LibrarySnapshot['cats'];
  collections: LibrarySnapshot['collections'];
}

export class CloudError extends Error {
  readonly code: string;
  readonly status: number;
  readonly retryAfterSeconds?: number;

  constructor(message: string, code: string, status = 0, retryAfterSeconds?: number) {
    super(message);
    this.name = 'CloudError';
    this.code = code;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

export const API_URL = (import.meta.env?.VITE_API_URL || 'https://mewseum-api.vyasdevgna.workers.dev').replace(/\/+$/, '');
const VAULT_PREFERENCE = 'cloud-vault-v1:' + API_URL;
const RECOVERY_KEY = /^mew_v1\.([a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})\.([a-f0-9]{64})$/;
const PREVIEW_BYTES = 512 * 1024;

function verifyApiUrl() {
  const url = new URL(API_URL);
  const localhost = ['localhost', '127.0.0.1'].includes(url.hostname);
  if (url.protocol !== 'https:' && !(import.meta.env?.DEV && localhost && url.protocol === 'http:')) {
    throw new CloudError('Cloud features require a secure API address.', 'insecure_api');
  }
}

async function api<T>(path: string, options: { method?: string; key?: string; body?: unknown; timeoutMs?: number } = {}): Promise<T> {
  verifyApiUrl();
  if (import.meta.env?.PROD) throw new CloudError('Cloud processing is disabled. Update Mewseum to use on-device AI.', 'cloud_disabled', 410);
  const controller = new AbortController();
  const timeout = window.setTimeout(() => controller.abort(), options.timeoutMs || 30_000);
  try {
    const response = await fetch(API_URL + path, {
      method: options.method || 'GET',
      credentials: 'omit',
      cache: 'no-store',
      referrerPolicy: 'no-referrer',
      signal: controller.signal,
      headers: {
        ...(options.key ? { Authorization: 'Bearer ' + options.key } : {}),
        ...(options.body === undefined ? {} : { 'Content-Type': 'application/json' }),
      },
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
    });
    const value = await response.json().catch(() => null);
    if (!response.ok) {
      const retry = Number(response.headers.get('Retry-After'));
      throw new CloudError(
        typeof value?.error?.message === 'string' ? value.error.message : 'The cloud request could not finish. Your local collection remains available.',
        typeof value?.error?.code === 'string' ? value.error.code : 'cloud_error',
        response.status,
        Number.isFinite(retry) && retry > 0 ? retry : undefined,
      );
    }
    if (value === null) throw new CloudError('The cloud service returned an unreadable response.', 'invalid_response', response.status);
    return value as T;
  } catch (error) {
    if (error instanceof CloudError) throw error;
    if (controller.signal.aborted) throw new CloudError('The cloud request took too long. Your local collection is unchanged; please try again.', 'timeout');
    throw new CloudError('Cloud features are unavailable right now. Check your connection and try again; your local collection remains available.', 'network_error');
  } finally {
    window.clearTimeout(timeout);
  }
}

export async function getCapabilities(): Promise<CloudCapabilities> {
  return api<CloudCapabilities>('/v1/capabilities');
}

/** Reads only the local connection. Never logs or sends the recovery key. */
export async function getVault(): Promise<CloudVault | undefined> {
  const vault = await getPreference<CloudVault>(VAULT_PREFERENCE);
  if (!vault || !RECOVERY_KEY.test(vault.recoveryKey) || vault.apiUrl !== API_URL) return undefined;
  return vault;
}

export interface CloudOperationOptions { expectedVaultId?: string }

async function requiredVault(expectedVaultId?: string) {
  const vault = await getVault();
  if (!vault) throw new CloudError('Connect a private vault in Settings first.', 'vault_required', 401);
  if (expectedVaultId && vault.vaultId !== expectedVaultId) throw new CloudError('The connected vault changed. Review the destination before continuing.', 'vault_changed', 409);
  return vault;
}

/** Call only after the user explicitly chooses to create a cloud vault. */
export async function createVault(): Promise<CloudVault> {
  const create = async () => {
    const existing = await getVault();
    if (existing) return existing;
    const result = await api<{ vaultId: string; recoveryKey: string; revision: number }>('/v1/vaults', {
      method: 'POST',
      body: { consent: true },
    });
    if (!RECOVERY_KEY.test(result.recoveryKey)) throw new CloudError('The recovery key could not be read. Please try again.', 'invalid_response');
    const vault: CloudVault = { vaultId: result.vaultId, recoveryKey: result.recoveryKey, revision: result.revision, apiUrl: API_URL };
    await setPreference(VAULT_PREFERENCE, vault);
    return vault;
  };
  // Coalesce the action across tabs where the browser supports Web Locks.
  return navigator.locks ? navigator.locks.request('mewseum-cloud-vault', create) : create();
}

/** Validates the supplied key before replacing this device's saved connection. Does not change local pictures. */
export async function recoverVault(input: string): Promise<CloudVault> {
  const recoveryKey = input.trim();
  if (!RECOVERY_KEY.test(recoveryKey)) throw new CloudError('Paste the complete Mewseum recovery key.', 'invalid_recovery_key', 400);
  const result = await api<{ vaultId: string; revision: number; createdAt: string }>('/v1/vault', { key: recoveryKey });
  const vault: CloudVault = { vaultId: result.vaultId, recoveryKey, revision: result.revision, createdAt: result.createdAt, apiUrl: API_URL };
  await setPreference(VAULT_PREFERENCE, vault);
  return vault;
}

export function metadataSnapshot(snapshot: LibrarySnapshot): CloudMetadataSnapshot {
  return {
    photos: snapshot.photos.map((photo) => {
      // Original bytes and browser previews never go into metadata sync.
      const { original: _original, preview: _preview, ...metadata } = photo;
      return metadata;
    }),
    cats: snapshot.cats,
    collections: snapshot.collections,
  };
}

/** Saves the explicitly supplied metadata. A stale revision remains an error; no forced retry or local merge occurs. */
export async function syncMetadata(snapshot: LibrarySnapshot, options: CloudOperationOptions = {}): Promise<{ revision: number; synced: true; originalsBackedUp: false }> {
  const vault = await requiredVault(options.expectedVaultId);
  const metadata = metadataSnapshot(snapshot);
  if (new TextEncoder().encode(JSON.stringify(metadata)).byteLength > 512 * 1024) {
    throw new CloudError('This preview supports 512 KiB of cloud metadata. Export your full archive to keep everything.', 'library_limit', 413);
  }
  const result = await api<{ revision: number; synced: true; originalsBackedUp: false }>('/v1/library', {
    method: 'PUT',
    key: vault.recoveryKey,
    body: { revision: vault.revision, snapshot: metadata },
  });
  // A connection changed during the request must not be overwritten by its old response.
  const current = await getVault();
  if (current?.recoveryKey === vault.recoveryKey) {
    await setPreference(VAULT_PREFERENCE, { ...current, revision: result.revision, lastSyncedAt: new Date().toISOString() });
  }
  return result;
}

/** Review/export only. Nothing returned here is silently applied to IndexedDB. */
export async function getCloudMetadata(options: CloudOperationOptions = {}): Promise<{ revision: number; snapshot: CloudMetadataSnapshot; updatedAt: string | null }> {
  const vault = await requiredVault(options.expectedVaultId);
  return api('/v1/library', { key: vault.recoveryKey });
}

async function jpegPreview(photo: PhotoRecord): Promise<Blob> {
  const blob = photo.preview;
  let source: CanvasImageSource;
  let width: number;
  let height: number;
  let dispose = () => {};
  try {
    let bitmap: ImageBitmap | undefined;
    if (typeof createImageBitmap === 'function') {
      try { bitmap = await createImageBitmap(blob); } catch { /* Decode with an image element below. */ }
    }
    if (bitmap) {
      const image = bitmap;
      source = image; width = image.width; height = image.height;
      dispose = () => image.close();
    } else {
      const url = URL.createObjectURL(blob);
      dispose = () => URL.revokeObjectURL(url);
      const image = new Image();
      image.src = url;
      await image.decode();
      source = image; width = image.naturalWidth; height = image.naturalHeight;
    }
    if (!width || !height || width * height > 50_000_000) throw new CloudError('This preview cannot be decoded safely.', 'invalid_preview');
    const canvas = document.createElement('canvas');
    const context = canvas.getContext('2d');
    if (!context) throw new CloudError('This browser could not prepare a photo preview.', 'preview_unavailable');
    let maxSide = 1024;
    for (let attempt = 0; attempt < 6; attempt++) {
      const scale = Math.min(1, maxSide / Math.max(width, height));
      canvas.width = Math.max(1, Math.round(width * scale));
      canvas.height = Math.max(1, Math.round(height * scale));
      context.fillStyle = '#f7f3ec';
      context.fillRect(0, 0, canvas.width, canvas.height);
      context.drawImage(source, 0, 0, canvas.width, canvas.height);
      const preview = await new Promise<Blob>((resolve, reject) => canvas.toBlob(
        result => result ? resolve(result) : reject(new CloudError('The preview could not be prepared.', 'preview_unavailable')),
        'image/jpeg',
        attempt === 0 ? 0.82 : 0.7,
      ));
      if (preview.type === 'image/jpeg' && preview.size <= PREVIEW_BYTES) return preview;
      maxSide = Math.round(maxSide * 0.75);
    }
    throw new CloudError('This preview is too large for cloud suggestions. Manual tags still work.', 'preview_too_large', 413);
  } catch (error) {
    if (error instanceof CloudError) throw error;
    throw new CloudError('This picture could not be prepared for a suggestion. Your original is unchanged.', 'invalid_preview');
  } finally {
    dispose();
  }
}

function dataUrl(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => typeof reader.result === 'string' ? resolve(reader.result) : reject(new CloudError('The preview could not be read.', 'invalid_preview'));
    reader.onerror = () => reject(new CloudError('The preview could not be read.', 'invalid_preview'));
    reader.readAsDataURL(blob);
  });
}

/** Call only after the user agrees to send this reduced preview to Cloudflare Workers AI. */
export async function analyzePhoto(photo: PhotoRecord, options: CloudOperationOptions = {}): Promise<CloudAnalysis> {
  const vault = await requiredVault(options.expectedVaultId);
  const preview = await jpegPreview(photo);
  return api<CloudAnalysis>('/v1/analyze', {
    method: 'POST',
    key: vault.recoveryKey,
    body: { consent: true, imageDataUrl: await dataUrl(preview) },
    timeoutMs: 90_000,
  });
}

/** Removes cloud data first; local pictures are retained and the key is cleared only after success. */
export async function deleteVault(): Promise<{ deleted: true; localCollectionUnchanged: true }> {
  const vault = await requiredVault();
  const result = await api<{ deleted: true; localCollectionUnchanged: true }>('/v1/vault', { method: 'DELETE', key: vault.recoveryKey });
  const current = await getVault();
  if (current?.recoveryKey === vault.recoveryKey) await deletePreference(VAULT_PREFERENCE);
  return result;
}

