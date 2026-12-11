package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.configservice.entity.Configuration
import java.time.Instant
import java.util.UUID

@Serdeable
data class EffectiveConfigurationResponse(
    val uid: UUID? = null,
    val appName: String,
    val configName: String,
    // `type` and `version` are derived from `sources.last()` (highest-priority source) — kept as
    // top-level fields for backwards compatibility with the C++ client that parses them directly.
    val type: String,
    val version: String,
    val mimeType: String,
    val strategy: String,
    val strategyVersion: Int,
    val downloadUrl: String,
    val checksum: String,
    val sources: List<EffectiveConfigurationSourceDto>,
    val createdAt: Instant? = null,
    val modifiedAt: Instant? = null,
    val requestedMaxVersion: String? = null,
)

@Serdeable
data class EffectiveConfigurationSourceDto(
    val type: String,
    val uid: UUID,
    val accountUid: UUID? = null,
    val userUid: UUID? = null,
    val version: String,
    val mimeType: String,
    val checksum: String,
    val createdByUid: UUID? = null,
    val modifiedByUid: UUID? = null,
) {
    companion object {
        fun from(entity: Configuration): EffectiveConfigurationSourceDto = EffectiveConfigurationSourceDto(
            type = entity.type.value,
            uid = entity.uid,
            accountUid = entity.accountUid,
            userUid = entity.userUid,
            version = entity.versionString,
            mimeType = entity.mimeType,
            checksum = entity.contentSha256,
            createdByUid = entity.createdByUid,
            modifiedByUid = entity.modifiedByUid
        )
    }
}
