export type StorageStatus = 'local' | 'uploading' | 'backed-up' | 'error';
export type AnalysisStatus = 'idle' | 'processing' | 'complete' | 'failed';

export interface AnalysisObservation {
  model: string;
  version?: string;
  analysedAt: string;
  description?: string;
  tags: string[];
  source: 'cloud' | 'device';
}

/** Original bytes and previews live in IndexedDB, never localStorage. */
export interface PhotoRecord {
  id: string;
  fileName: string;
  mimeType: string;
  /** Older records omit this field and are images. */
  mediaType?: 'image' | 'video';
  /** Video duration in seconds, when exposed by the browser. */
  duration?: number;
  byteSize: number;
  width: number;
  height: number;
  hash: string;
  original: Blob;
  preview: Blob;
  importedAt: string;
  capturedAt?: string;
  updatedAt: string;
  caption: string;
  catIds: string[];
  tags: string[];
  suggestedTags: string[];
  rejectedTags: string[];
  ocrText?: string;
  sourceUrl?: string;
  favorite: boolean;
  storageStatus: StorageStatus;
  analysisStatus: AnalysisStatus;
  analysis?: AnalysisObservation;
  cloudId?: string;
  error?: string;
  isDemo?: false;
}

export interface CatProfile {
  id: string;
  name: string;
  nickname?: string;
  aliases: string[];
  note: string;
  coverPhotoId?: string;
  createdAt: string;
  updatedAt: string;
}

export interface CollectionRule {
  catIds?: string[];
  tags?: string[];
  favoritesOnly?: boolean;
}

export interface CollectionRecord {
  id: string;
  name: string;
  description: string;
  photoIds: string[];
  excludedPhotoIds: string[];
  rule?: CollectionRule;
  color?: string;
  createdAt: string;
  updatedAt: string;
}

export interface LibrarySnapshot {
  photos: PhotoRecord[];
  cats: CatProfile[];
  collections: CollectionRecord[];
}

export interface ImportFailure { fileName: string; message: string }
export interface ImportResult {
  imported: PhotoRecord[];
  duplicates: PhotoRecord[];
  errors: ImportFailure[];
}

export interface SearchFilters {
  catId?: string;
  catIds?: string[];
  tag?: string;
  tags?: string[];
  favoritesOnly?: boolean;
  from?: string;
  to?: string;
}
