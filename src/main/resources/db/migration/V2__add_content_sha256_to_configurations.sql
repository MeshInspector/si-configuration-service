ALTER TABLE configurations
    ADD COLUMN IF NOT EXISTS content_sha256 VARCHAR(64);
