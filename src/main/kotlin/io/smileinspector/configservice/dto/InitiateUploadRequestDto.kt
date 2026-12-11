package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.configservice.entity.ConfigurationType
import java.util.UUID

@Serdeable
data class InitiateUploadRequestDto(
    val appName: String,
    val configName: String,
    val version: String,
    val mimeType: String,
    val type: ConfigurationType = ConfigurationType.DEFAULT,
    val accountUid: UUID? = null,
    val userUid: UUID? = null,
    val configurationSetUid: UUID? = null,
)
