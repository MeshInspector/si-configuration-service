package io.smileinspector.configservice.client.dto

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import java.util.UUID

@Serdeable
@Introspected
data class UserUidsRequestDto(val uids: List<UUID>)

@Serdeable
@Introspected
data class UserUidsResponseDto(val items: List<UserResponseDto> = emptyList())
