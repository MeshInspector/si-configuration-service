-- An effective configuration is a merge cache keyed on its sources. Once a source is deleted the
-- row can never be produced again, so it has to go with it. The original ON DELETE SET NULL kept
-- the row and blanked the slot instead, leaving a catalog entry nothing can reproduce.

-- Rows already orphaned this way. Their merged S3 objects are unreachable from here and stay
-- behind; every path that runs through EffectiveConfigurationService deletes them properly.
DELETE FROM effective_configurations
WHERE default_source_uid IS NULL
  AND account_source_uid IS NULL
  AND user_source_uid IS NULL;

DO
$$
    DECLARE
        source_fk TEXT;
    BEGIN
        FOR source_fk IN
            SELECT con.conname
            FROM pg_constraint con
                     JOIN pg_class rel ON rel.oid = con.conrelid
                     JOIN pg_attribute att
                          ON att.attrelid = con.conrelid AND att.attnum = ANY (con.conkey)
            WHERE rel.relname = 'effective_configurations'
              AND con.contype = 'f'
              AND att.attname IN ('default_source_uid', 'account_source_uid', 'user_source_uid')
            LOOP
                EXECUTE format('ALTER TABLE effective_configurations DROP CONSTRAINT %I', source_fk);
            END LOOP;
    END
$$;

ALTER TABLE effective_configurations
    ADD CONSTRAINT fk_effective_configurations_default_source
        FOREIGN KEY (default_source_uid) REFERENCES configurations (uid) ON DELETE CASCADE,
    ADD CONSTRAINT fk_effective_configurations_account_source
        FOREIGN KEY (account_source_uid) REFERENCES configurations (uid) ON DELETE CASCADE,
    ADD CONSTRAINT fk_effective_configurations_user_source
        FOREIGN KEY (user_source_uid) REFERENCES configurations (uid) ON DELETE CASCADE;
