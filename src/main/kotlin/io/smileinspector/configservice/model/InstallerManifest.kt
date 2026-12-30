package io.smileinspector.configservice.model

import io.micronaut.serde.annotation.Serdeable

@Serdeable
data class InstallerManifest(
    val schemaVersion: Int,
    val version: String,
    val tag: String,
    val commit: String,
    val publishedAt: String,
    val files: List<InstallerFile>,
)

@Serdeable
data class InstallerFile(
    val platform: String,
    val name: String,
    val key: String,
    val size: Long,
    val sha256: String,
)
