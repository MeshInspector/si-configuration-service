package io.smileinspector.configservice.client.dto

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import java.util.UUID

@Serdeable
@Introspected
data class PermissionsResponseDto(
    val userUid: UUID,
    val userEmail: String,
    val disabled: Boolean,
    val username: String,
    val accountUid: UUID,
    val accountName: String,
    val permissions: List<Permission>
) {
    @Serdeable
    @Introspected
    data class Permission(
        val permissionUid: UUID,
        val permissionCode: String
    )
}
