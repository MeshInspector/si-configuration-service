ALTER TABLE configurations
    ALTER COLUMN content_sha256 SET NOT NULL;

ALTER TABLE configurations
    ADD CONSTRAINT ck_configurations_content_sha256 CHECK (content_sha256 ~ '^[0-9a-f]{64}$');
