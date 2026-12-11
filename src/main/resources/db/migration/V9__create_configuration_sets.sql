-- A configuration set is a named, versioned group of configurations applied together to an
-- account, a user, or everyone. The portal calls it a Customization Preset.

CREATE TABLE IF NOT EXISTS configuration_sets (
    id              BIGSERIAL PRIMARY KEY,
    uid             UUID          NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    name            VARCHAR(255)  NOT NULL,
    version         INTEGER[]     NOT NULL,
    type            VARCHAR(32)   NOT NULL,
    account_uid     UUID,
    user_uid        UUID,
    app_names       TEXT[]        NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    modified_at     TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by_uid  UUID          NOT NULL,
    modified_by_uid UUID          NOT NULL,

    CONSTRAINT uq_configuration_sets_natural_key
        UNIQUE NULLS NOT DISTINCT (name, type, account_uid, user_uid, version)
);

CREATE INDEX idx_configuration_sets_scope ON configuration_sets (type, account_uid, user_uid);
CREATE INDEX idx_configuration_sets_modified_at ON configuration_sets (modified_at DESC);

-- Members are ordinary configurations. Null for anything created outside a set, which is every
-- row that exists today and everything the per-configuration endpoints still create.
ALTER TABLE configurations
    ADD COLUMN configuration_set_uid UUID
        REFERENCES configuration_sets (uid) ON DELETE CASCADE;

CREATE INDEX idx_configurations_set_uid ON configurations (configuration_set_uid);
