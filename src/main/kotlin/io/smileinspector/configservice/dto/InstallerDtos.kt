package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.configservice.model.InstallerVersion
import io.smileinspector.configservice.model.InstallerVersionPage

@Serdeable
data class InstallerVersionResponseDto(
    val version: String,
    val tag: String,
    val status: String,
    val publishedAt: String,
    val commit: String,
    val files: List<InstallerFileResponseDto>,
    val createdBy: String,
    val createdAt: String,
    val updatedBy: String,
    val updatedAt: String,
) {
    companion object {
        fun from(version: InstallerVersion) = InstallerVersionResponseDto(
            version = version.version,
            tag = version.tag,
            status = version.status.name,
            publishedAt = version.publishedAt.toString(),
            commit = version.commit,
            files = version.files.map { InstallerFileResponseDto(it.platform, it.name, it.size, it.sha256) },
            createdBy = version.createdBy,
            createdAt = version.createdAt.toString(),
            updatedBy = version.updatedBy,
            updatedAt = version.updatedAt.toString(),
        )
    }
}

@Serdeable
data class InstallerFileResponseDto(
    val platform: String,
    val name: String,
    val size: Long,
    val sha256: String,
)

@Serdeable
data class InstallerVersionListResponseDto(
    val items: List<InstallerVersionResponseDto>,
    val nextCursor: String?,
) {
    companion object {
        fun from(page: InstallerVersionPage) =
            InstallerVersionListResponseDto(page.items.map(InstallerVersionResponseDto::from), page.nextCursor)
    }
}

@Serdeable
data class InstallerSyncResponseDto(
    /** versions that became available */
    val added: List<String>,
    /** versions whose files are no longer in S3 */
    val expired: List<String>,
    /** releases without a manifest: still being uploaded, or the upload failed */
    val pendingTags: List<String>,
    val rejected: List<RejectedInstallerDto>,
)

@Serdeable
data class RejectedInstallerDto(val tag: String, val reason: String)
