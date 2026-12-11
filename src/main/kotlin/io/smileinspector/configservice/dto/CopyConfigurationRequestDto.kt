package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.configservice.entity.ConfigurationType
import jakarta.validation.constraints.Pattern
import java.util.UUID

@Serdeable
data class CopyConfigurationRequestDto(
    val version: String? = null,
    @field:Pattern(regexp = """.*\S.*""", message = "appName must not be blank")
    val appName: String? = null,
    val type: ConfigurationType? = null,
    val accountUid: UUID? = null,
    val userUid: UUID? = null,
    val configurationSetUid: UUID? = null,
)
