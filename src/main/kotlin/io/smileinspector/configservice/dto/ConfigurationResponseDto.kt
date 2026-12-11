package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.configservice.entity.Configuration
import java.util.UUID

@Serdeable
data class ConfigurationResponseDto(
    val type: String,
    val uid: UUID,
    val accountUid: UUID? = null,
    val userUid: UUID? = null,
    val appName: String,
    val configName: String,
    val version: String,
    val downloadUrl: String,
    val mimeType: String,
    val checksum: String,
    val createdByUid: UUID? = null,
    val modifiedByUid: UUID? = null,
    val configurationSetUid: UUID? = null,
) {
    companion object {
        fun from(entity: Configuration, downloadUrl: String): ConfigurationResponseDto =
            ConfigurationResponseDto(
                type = entity.type.value,
                uid = entity.uid,
                accountUid = entity.accountUid,
                userUid = entity.userUid,
                appName = entity.appName,
                configName = entity.configName,
                version = entity.versionString,
                downloadUrl = downloadUrl,
                mimeType = entity.mimeType,
                checksum = entity.contentSha256,
                createdByUid = entity.createdByUid,
                modifiedByUid = entity.modifiedByUid,
                configurationSetUid = entity.configurationSetUid,
            )
    }
}
