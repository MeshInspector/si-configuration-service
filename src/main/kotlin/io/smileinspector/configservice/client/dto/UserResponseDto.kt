package io.smileinspector.configservice.client.dto

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import java.util.UUID

@Serdeable
@Introspected
data class UserResponseDto(
    val firstName: String,
    val lastName: String,
    val email: String,
    var accountUid: UUID,
    var accountName: String,
    val username: String,
    val disabled: Boolean = false,
    val systemUser: Boolean = false,
    val uid: UUID = UUID.randomUUID(), //Just to avoid checks
)
