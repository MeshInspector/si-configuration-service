CREATE TABLE IF NOT EXISTS configurations (
    id              BIGSERIAL PRIMARY KEY,
    uid             UUID          NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    version_major   INTEGER       NOT NULL,
    version_minor   INTEGER       NOT NULL,
    version_patch   INTEGER       NOT NULL,
    version_build   INTEGER       NOT NULL,
    app_name        VARCHAR(255)  NOT NULL,
    type            VARCHAR(32)   NOT NULL,
    config_uid      UUID,
    config_name     VARCHAR(255)  NOT NULL,
    s3key           VARCHAR(1024) NOT NULL,
    mime_type       VARCHAR(255)  NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    modified_at     TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by_uid  UUID          NOT NULL,
    modified_by_uid UUID          NOT NULL,

    CONSTRAINT uq_configurations_natural_key
        UNIQUE NULLS NOT DISTINCT (
            app_name,
            config_name,
            type,
            config_uid,
            version_major,
            version_minor,
            version_patch,
            version_build
        )
);

CREATE INDEX IF NOT EXISTS idx_configurations_exact_effective
    ON configurations (
        app_name,
        config_name,
        type,
        config_uid,
        version_major DESC,
        version_minor DESC,
        version_patch DESC,
        version_build DESC
    );

CREATE INDEX IF NOT EXISTS idx_configurations_by_config_name
    ON configurations (
        config_name,
        version_major DESC,
        version_minor DESC,
        version_patch DESC,
        version_build DESC,
        app_name,
        type,
        config_uid
    );
