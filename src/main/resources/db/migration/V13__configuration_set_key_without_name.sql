-- No replacement: the rule is an overlap of app_names, which ConfigurationSetService enforces.

ALTER TABLE configuration_sets
    DROP CONSTRAINT IF EXISTS uq_configuration_sets_natural_key;
