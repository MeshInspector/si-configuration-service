-- 1. Drop unused columns.
ALTER TABLE effective_configurations
    DROP COLUMN IF EXISTS merge_input_hash,
    DROP COLUMN IF EXISTS target_user_uid,
    DROP COLUMN IF EXISTS target_account_uid;

-- 2. Add resolved_version_* (initially nullable so we can backfill).
ALTER TABLE effective_configurations
    ADD COLUMN resolved_version_major INTEGER,
    ADD COLUMN resolved_version_minor INTEGER,
    ADD COLUMN resolved_version_patch INTEGER,
    ADD COLUMN resolved_version_build INTEGER;

-- 3. Backfill resolved_version_* from the winning source (last non-null FK in priority
--    order default → account → user). Orphan rows (all FK NULL) get (0,0,0,0).
UPDATE effective_configurations ec
SET resolved_version_major = c.version_major,
    resolved_version_minor = c.version_minor,
    resolved_version_patch = c.version_patch,
    resolved_version_build = c.version_build
FROM configurations c
WHERE c.uid = COALESCE(ec.user_source_uid, ec.account_source_uid, ec.default_source_uid);

UPDATE effective_configurations
SET resolved_version_major = 0,
    resolved_version_minor = 0,
    resolved_version_patch = 0,
    resolved_version_build = 0
WHERE resolved_version_major IS NULL;

-- 4. Backfill requested_max_version_* nullable → fill defaults if any are null.
UPDATE effective_configurations
SET requested_max_version_major = COALESCE(requested_max_version_major, 0),
    requested_max_version_minor = COALESCE(requested_max_version_minor, 0),
    requested_max_version_patch = COALESCE(requested_max_version_patch, 0),
    requested_max_version_build = COALESCE(requested_max_version_build, 0);

-- 5. Make the version columns NOT NULL.
ALTER TABLE effective_configurations
    ALTER COLUMN resolved_version_major SET NOT NULL,
    ALTER COLUMN resolved_version_minor SET NOT NULL,
    ALTER COLUMN resolved_version_patch SET NOT NULL,
    ALTER COLUMN resolved_version_build SET NOT NULL,
    ALTER COLUMN requested_max_version_major SET NOT NULL,
    ALTER COLUMN requested_max_version_minor SET NOT NULL,
    ALTER COLUMN requested_max_version_patch SET NOT NULL,
    ALTER COLUMN requested_max_version_build SET NOT NULL;
