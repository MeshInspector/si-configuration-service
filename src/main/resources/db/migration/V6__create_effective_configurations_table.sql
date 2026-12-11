CREATE TABLE IF NOT EXISTS effective_configurations (
    id                            BIGSERIAL PRIMARY KEY,
    uid                           UUID          NOT NULL UNIQUE DEFAULT gen_random_uuid(),

    strategy                      VARCHAR(64)   NOT NULL,
    strategy_version              INTEGER       NOT NULL,
    app_name                      VARCHAR(255)  NOT NULL,
    config_name                   VARCHAR(255)  NOT NULL,

    object_key                    VARCHAR(1024) NOT NULL,
    merge_input_hash              VARCHAR(64),

    mime_type                     VARCHAR(255)  NOT NULL,
    content_sha256                VARCHAR(64),

    target_user_uid               UUID,
    target_account_uid            UUID,
    requested_max_version_major   INTEGER,
    requested_max_version_minor   INTEGER,
    requested_max_version_patch   INTEGER,
    requested_max_version_build   INTEGER,

    default_source_uid            UUID REFERENCES configurations (uid) ON DELETE SET NULL,
    account_source_uid            UUID REFERENCES configurations (uid) ON DELETE SET NULL,
    user_source_uid               UUID REFERENCES configurations (uid) ON DELETE SET NULL,

    created_at                    TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    modified_at                   TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_effective_configurations_key
        UNIQUE (strategy, strategy_version, app_name, config_name, object_key)
);

CREATE INDEX IF NOT EXISTS idx_effective_configurations_modified_at
    ON effective_configurations (modified_at DESC);

CREATE INDEX IF NOT EXISTS idx_effective_configurations_default_source
    ON effective_configurations (default_source_uid);

CREATE INDEX IF NOT EXISTS idx_effective_configurations_account_source
    ON effective_configurations (account_source_uid);

CREATE INDEX IF NOT EXISTS idx_effective_configurations_user_source
    ON effective_configurations (user_source_uid);
