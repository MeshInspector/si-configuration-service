-- Collapse the four-part version columns into one INTEGER[] per version.
-- PostgreSQL compares int[] element-wise, so `<=`, `>=` and ORDER BY are numeric per part
-- (1.10 > 1.2) and a plain btree index serves both range scans and sorting.

-- === configurations: version_{major,minor,patch,build} -> version ===

ALTER TABLE configurations ADD COLUMN version INTEGER[];

UPDATE configurations
SET version = ARRAY[version_major, version_minor, version_patch, version_build];

ALTER TABLE configurations ALTER COLUMN version SET NOT NULL;

ALTER TABLE configurations DROP CONSTRAINT IF EXISTS uq_configurations_natural_key;
DROP INDEX IF EXISTS idx_configurations_exact_effective;
DROP INDEX IF EXISTS idx_configurations_by_config_name;
DROP INDEX IF EXISTS idx_configurations_version;

ALTER TABLE configurations
    DROP COLUMN version_major,
    DROP COLUMN version_minor,
    DROP COLUMN version_patch,
    DROP COLUMN version_build;

ALTER TABLE configurations
    ADD CONSTRAINT uq_configurations_natural_key
    UNIQUE NULLS NOT DISTINCT (app_name, config_name, type, account_uid, user_uid, version);

CREATE INDEX idx_configurations_exact_effective
    ON configurations (app_name, config_name, type, account_uid, user_uid, version DESC);

CREATE INDEX idx_configurations_by_config_name
    ON configurations (config_name, version DESC, app_name, type);

CREATE INDEX idx_configurations_version ON configurations (version);

-- === effective_configurations: resolved_* and requested_max_* -> two array columns ===

ALTER TABLE effective_configurations
    ADD COLUMN resolved_version INTEGER[],
    ADD COLUMN requested_max_version INTEGER[];

UPDATE effective_configurations
SET resolved_version = ARRAY[
        resolved_version_major, resolved_version_minor,
        resolved_version_patch, resolved_version_build
    ],
    requested_max_version = ARRAY[
        requested_max_version_major, requested_max_version_minor,
        requested_max_version_patch, requested_max_version_build
    ];

ALTER TABLE effective_configurations
    ALTER COLUMN resolved_version SET NOT NULL,
    ALTER COLUMN requested_max_version SET NOT NULL;

ALTER TABLE effective_configurations
    DROP COLUMN resolved_version_major,
    DROP COLUMN resolved_version_minor,
    DROP COLUMN resolved_version_patch,
    DROP COLUMN resolved_version_build,
    DROP COLUMN requested_max_version_major,
    DROP COLUMN requested_max_version_minor,
    DROP COLUMN requested_max_version_patch,
    DROP COLUMN requested_max_version_build;

CREATE INDEX idx_effective_configurations_requested_max_version
    ON effective_configurations (requested_max_version DESC);
