ALTER TABLE configurations ADD COLUMN IF NOT EXISTS account_uid UUID;
ALTER TABLE configurations ADD COLUMN IF NOT EXISTS user_uid UUID;

-- Backfill ACCOUNT configs: config_uid IS the account UUID
UPDATE configurations SET account_uid = config_uid
WHERE type = 'ACCOUNT' AND account_uid IS NULL;

-- Backfill USER configs: config_uid IS the user UUID
UPDATE configurations SET user_uid = config_uid
WHERE type = 'USER' AND user_uid IS NULL;

CREATE INDEX IF NOT EXISTS idx_configurations_account_uid_type
    ON configurations (account_uid, type);

CREATE INDEX IF NOT EXISTS idx_configurations_user_uid
    ON configurations (user_uid);
