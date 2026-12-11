ALTER TABLE configurations DROP CONSTRAINT IF EXISTS uq_configurations_natural_key;
ALTER TABLE configurations
    ADD CONSTRAINT uq_configurations_natural_key
    UNIQUE NULLS NOT DISTINCT (
        app_name,
        config_name,
        type,
        account_uid,
        user_uid,
        version_major,
        version_minor,
        version_patch,
        version_build
    );

DROP INDEX IF EXISTS idx_configurations_exact_effective;
CREATE INDEX IF NOT EXISTS idx_configurations_exact_effective
    ON configurations (
        app_name,
        config_name,
        type,
        account_uid,
        user_uid,
        version_major DESC,
        version_minor DESC,
        version_patch DESC,
        version_build DESC
    );

DROP INDEX IF EXISTS idx_configurations_by_config_name;
CREATE INDEX IF NOT EXISTS idx_configurations_by_config_name
    ON configurations (
        config_name,
        version_major DESC,
        version_minor DESC,
        version_patch DESC,
        version_build DESC,
        app_name,
        type
    );

ALTER TABLE configurations DROP COLUMN IF EXISTS config_uid;
