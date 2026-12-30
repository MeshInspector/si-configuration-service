package io.smileinspector.configservice.auth.context

import io.micronaut.security.authentication.Authentication
import io.micronaut.security.utils.SecurityService
import io.smileinspector.configservice.auth.permission.Permission
import jakarta.inject.Singleton
import java.util.UUID

const val USER_UID_ATTR = "userUid"
const val USER_EMAIL_ATTR = "userEmail"
const val USER_DISABLED_ATTR = "disabled"
const val ACCOUNT_UID_ATTR = "accountUid"
const val ACCOUNT_NAME_ATTR = "accountName"

@Singleton
open class UserSecurityContext(private val securityService: SecurityService) {

    open fun getCurrentUserUid(): UUID = authentication().attributes[USER_UID_ATTR] as UUID

    open fun getCurrentUserEmail(): String = authentication().attributes[USER_EMAIL_ATTR] as String

    open fun getAccountUid(): UUID = authentication().attributes[ACCOUNT_UID_ATTR] as UUID

    open fun findAccountUid(): UUID? = securityService.authentication.orElse(null)?.attributes?.get(ACCOUNT_UID_ATTR) as? UUID

    open fun getAccountName(): String = authentication().attributes[ACCOUNT_NAME_ATTR] as String

    open fun hasRootPermission(): Boolean = authentication().roles.contains(Permission.ROOT_ADMIN)

    open fun hasAccountAdminPermission(): Boolean = authentication().roles.contains(Permission.ACCOUNT_ADMIN)

    open fun hasSubAccountsPermission(): Boolean = authentication().roles.contains(Permission.MANAGE_SUB_ACCOUNTS)

    open fun hasCbctSegmentationPermission(): Boolean =
        authentication().roles.contains(Permission.ALLOW_AI_CBCT_SEGMENTATION)

    private fun authentication(): Authentication =
        securityService.authentication.orElseThrow { IllegalStateException("User is not authenticated") }
}
