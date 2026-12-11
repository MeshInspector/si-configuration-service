CREATE INDEX IF NOT EXISTS idx_configurations_version
    ON configurations (version_major, version_minor, version_patch, version_build);
