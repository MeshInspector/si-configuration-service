package io.smileinspector.configservice.model

import java.time.Instant

enum class InstallerStatus {
    READY,
    EXPIRED,
}

data class InstallerVersion(
    val version: String,
    val tag: String,
    val status: InstallerStatus,
    val publishedAt: Instant,
    val commit: String,
    val files: List<InstallerFile>,
    val createdBy: String,
    val createdAt: Instant,
    val updatedBy: String,
    val updatedAt: Instant,
)

data class InstallerVersionState(val version: String, val tag: String, val status: InstallerStatus)

data class InstallerVersionPage(val items: List<InstallerVersion>, val nextCursor: String?)
