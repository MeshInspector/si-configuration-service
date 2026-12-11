package io.smileinspector.configservice.dto

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue
import io.micronaut.serde.annotation.Serdeable
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size
import java.util.UUID

const val BULK_CONFIGURATION_MAX_ITEMS = 50

@Serdeable
enum class BulkConfigurationKind(@get:JsonValue val value: String) {
    EFFECTIVE("effective"),
    EXACT("exact");

    companion object {
        @JvmStatic
        @JsonCreator
        fun fromValue(value: String): BulkConfigurationKind =
            entries.firstOrNull { it.value.equals(value, ignoreCase = true) }
                ?: throw IllegalArgumentException(
                    "Unknown bulk item type '$value'. Expected one of: ${entries.joinToString { it.value }}"
                )
    }
}

@Serdeable
data class BulkConfigurationRequestDto(
    @field:NotEmpty
    @field:Size(max = BULK_CONFIGURATION_MAX_ITEMS)
    val items: List<BulkConfigurationItemDto>,
)

@Serdeable
data class BulkConfigurationItemDto(
    val type: BulkConfigurationKind,
    val appName: String? = null,
    val configName: String? = null,
    val maxVersion: String? = null,
    val userUid: UUID? = null,
    val uid: UUID? = null,
)

@Serdeable
data class BulkConfigurationResponseDto(
    val items: List<BulkConfigurationResultDto>,
)

@Serdeable
data class BulkConfigurationResultDto(
    val request: BulkConfigurationItemDto,
    val status: Int,
    val effective: EffectiveConfigurationResponse? = null,
    val configuration: ConfigurationResponseDto? = null,
    val error: String? = null,
)
