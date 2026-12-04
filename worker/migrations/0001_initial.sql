PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS vaults (
  id TEXT PRIMARY KEY,
  key_hash TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'deleting')),
  created_at TEXT NOT NULL,
  updated_at TEXT,
  revision INTEGER NOT NULL DEFAULT 0,
  write_id TEXT,
  snapshot TEXT NOT NULL
);

CREATE VIRTUAL TABLE IF NOT EXISTS photo_search USING fts5(
  vault_id UNINDEXED,
  photo_id UNINDEXED,
  caption,
  filename,
  tags,
  cat_names,
  ocr_text,
  tokenize = 'unicode61 remove_diacritics 2'
);

CREATE TABLE IF NOT EXISTS rate_buckets (
  bucket TEXT NOT NULL,
  window TEXT NOT NULL,
  count INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  PRIMARY KEY (bucket, window)
);
CREATE INDEX IF NOT EXISTS rate_expiry ON rate_buckets(expires_at);

CREATE TABLE IF NOT EXISTS analyses (
  vault_id TEXT NOT NULL REFERENCES vaults(id) ON DELETE CASCADE,
  hash TEXT NOT NULL,
  model TEXT NOT NULL,
  status TEXT NOT NULL CHECK (status IN ('processing', 'complete', 'failed')),
  attempt TEXT NOT NULL,
  result TEXT,
  updated_at TEXT NOT NULL,
  PRIMARY KEY (vault_id, hash, model)
);

CREATE TABLE IF NOT EXISTS media (
  vault_id TEXT NOT NULL REFERENCES vaults(id) ON DELETE CASCADE,
  hash TEXT NOT NULL,
  object_key TEXT NOT NULL,
  mime TEXT NOT NULL,
  size INTEGER NOT NULL CHECK (size > 0),
  filename TEXT NOT NULL,
  status TEXT NOT NULL CHECK (status IN ('pending', 'ready', 'deleting')),
  operation TEXT NOT NULL,
  updated_at TEXT NOT NULL,
  PRIMARY KEY (vault_id, hash)
);
CREATE TRIGGER IF NOT EXISTS media_quota BEFORE INSERT ON media
WHEN NOT EXISTS (SELECT 1 FROM media WHERE vault_id = NEW.vault_id AND hash = NEW.hash)
BEGIN
  SELECT CASE WHEN (SELECT COUNT(*) FROM media WHERE vault_id = NEW.vault_id) >= 200
    OR COALESCE((SELECT SUM(size) FROM media WHERE vault_id = NEW.vault_id), 0) + NEW.size > 262144000
  THEN RAISE(ABORT, 'media_quota') END;
END;

