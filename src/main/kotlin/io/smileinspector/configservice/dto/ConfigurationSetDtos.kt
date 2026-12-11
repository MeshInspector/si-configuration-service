package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.configservice.client.dto.AccountResponseDto
import io.smileinspector.configservice.client.dto.UserResponseDto
import io.smileinspector.configservice.entity.ConfigurationSet
import io.smileinspector.configservice.entity.ConfigurationType
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

@Serdeable
data class CreateConfigurationSetRequestDto(
    @field:NotBlank val name: String,
    @field:NotBlank val version: String,
    val type: ConfigurationType,
    @field:NotEmpty val appNames: List<@NotBlank String>,
    val accountUid: UUID? = null,
    val userUid: UUID? = null,
)

@Serdeable
data class UpdateConfigurationSetRequestDto(
    @field:Pattern(regexp = """.*\S.*""", message = "name must not be blank")
    val name: String? = null,
    @field:Size(min = 1, message = "appNames must not be empty")
    val appNames: List<@NotBlank String>? = null,
)

@Serdeable
data class ConfigurationSetAccountDto(
    val uid: UUID,
    val name: String,
) {
    companion object {
        fun from(account: AccountResponseDto): ConfigurationSetAccountDto =
            ConfigurationSetAccountDto(uid = account.uid, name = account.accountName)
    }
}

@Serdeable
data class ConfigurationSetUserDto(
    val uid: UUID,
    val firstName: String,
    val lastName: String,
    val email: String,
) {
    companion object {
        fun from(user: UserResponseDto): ConfigurationSetUserDto = ConfigurationSetUserDto(
            uid = user.uid,
            firstName = user.firstName,
            lastName = user.lastName,
            email = user.email,
        )
    }
}

@Serdeable
data class ConfigurationSetResponseDto(
    val uid: UUID,
    val name: String,
    val version: String,
    val type: String,
    val appNames: List<String>,
    val accountUid: UUID? = null,
    val userUid: UUID? = null,
    val account: ConfigurationSetAccountDto? = null,
    val user: ConfigurationSetUserDto? = null,
    val createdAt: Instant,
    val modifiedAt: Instant,
    val createdByUid: UUID,
    val modifiedByUid: UUID,
    val configurations: List<ConfigurationResponseDto> = emptyList(),
) {
    companion object {
        fun from(
            entity: ConfigurationSet,
            configurations: List<ConfigurationResponseDto> = emptyList(),
            user: ConfigurationSetUserDto? = null,
            account: ConfigurationSetAccountDto? = null,
        ): ConfigurationSetResponseDto = ConfigurationSetResponseDto(
            uid = entity.uid,
            name = entity.name,
            version = entity.versionString,
            type = entity.type.value,
            appNames = entity.appNames.toList(),
            accountUid = entity.accountUid,
            userUid = entity.userUid,
            account = account,
            user = user,
            createdAt = entity.createdAt,
            modifiedAt = entity.modifiedAt,
            createdByUid = entity.createdByUid,
            modifiedByUid = entity.modifiedByUid,
            configurations = configurations,
        )
    }
}

@Serdeable
data class ConfigurationSetListResponseDto(
    val items: List<ConfigurationSetResponseDto>,
    val totalCount: Long,
    val totalPages: Int,
    val pageNumber: Int,
    val hasNext: Boolean,
    val hasPrev: Boolean,
)
