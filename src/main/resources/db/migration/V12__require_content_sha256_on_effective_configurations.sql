-- direct-override rows point at their source configuration's object, and V11 gave every
-- configuration a real checksum, so the rows still holding NULL can take it from their
-- winning source. The s3key match keeps a re-uploaded source from lending its new checksum
-- to a row that still references the old object.
UPDATE effective_configurations e
   SET content_sha256 = c.content_sha256
  FROM configurations c
 WHERE e.content_sha256 IS NULL
   AND c.uid = COALESCE(e.user_source_uid, e.account_source_uid, e.default_source_uid)
   AND c.s3key = e.object_key;

-- What is left has no source left to ask; these rows are a cache that will be rebuilt on demand.
DELETE FROM effective_configurations WHERE content_sha256 IS NULL;

ALTER TABLE effective_configurations
    ALTER COLUMN content_sha256 SET NOT NULL;

ALTER TABLE effective_configurations
    ADD CONSTRAINT ck_effective_configurations_content_sha256 CHECK (content_sha256 ~ '^[0-9a-f]{64}$');
