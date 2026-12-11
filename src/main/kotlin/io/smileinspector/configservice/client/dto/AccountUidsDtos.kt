package io.smileinspector.configservice.client.dto

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import java.util.UUID

@Serdeable
@Introspected
data class AccountUidsRequestDto(val uids: List<UUID>)

@Serdeable
@Introspected
data class AccountResponseDto(
    val uid: UUID,
    val accountName: String,
)

@Serdeable
@Introspected
data class AccountUidsResponseDto(val items: List<AccountResponseDto> = emptyList())

@Serdeable
@Introspected
data class SubAccountsResponseDto(val items: List<AccountResponseDto> = emptyList())
