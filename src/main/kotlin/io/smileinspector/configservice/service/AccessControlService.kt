package io.smileinspector.configservice.service

import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.client.UsersApiClient
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.entity.EffectiveConfiguration
import io.smileinspector.configservice.exception.AccessDeniedException
import io.smileinspector.configservice.model.ConfigurationScope
import io.smileinspector.configservice.repository.ConfigurationRepository
import jakarta.inject.Singleton
import java.util.UUID

private const val SUB_ACCOUNTS_PAGE_SIZE = 100

enum class AccessAction(val value: String) {
    CREATE("create"),
    READ("read"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
}

@Singleton
open class AccessControlService(
    private val userSecurityContext: UserSecurityContext,
    private val usersApiClient: UsersApiClient,
    private val configurationRepository: ConfigurationRepository,
) {
    open fun requireViewDefaultConfigurations() {
        if (!userSecurityContext.hasRootPermission())
            throw accessDenied(AccessAction.LIST)
    }

    /**
     * Enforces the caller can access a configuration of the given scope (for create/read/update/
     * delete/view) and returns the resolved account UID for the scope. Folds access-check and
     * account resolution into a single pass so USER scope requires at most one UMS lookup.
     */
    open suspend fun requireAccessAndResolveAccount(
        scope: ConfigurationScope,
        action: AccessAction,
        uid: UUID? = null,
    ): UUID? {
        val isRoot = userSecurityContext.hasRootPermission()

        return when (scope.type) {
            ConfigurationType.DEFAULT -> {
                if (!isRoot) throw accessDenied(action, uid)
                null
            }

            ConfigurationType.ACCOUNT -> {
                val scopeAccountUid = requireNotNull(scope.accountUid)
                if (!isRoot && !canReachAccount(scopeAccountUid)) throw accessDenied(action, uid)
                scopeAccountUid
            }

            ConfigurationType.USER -> {
                val scopeUserUid = requireNotNull(scope.userUid)
                if (isCurrentUser(scopeUserUid)) return userSecurityContext.getAccountUid()
                val targetAccountUid = usersApiClient.fetchUser(scopeUserUid).accountUid
                if (!isRoot && !canReachAccount(targetAccountUid)) throw accessDenied(action, uid)
                targetAccountUid
            }
        }
    }

    open suspend fun resolveReachableAccountUids(): List<UUID> {
        val ownAccountUid = userSecurityContext.getAccountUid()
        if (!userSecurityContext.hasSubAccountsPermission()) return listOfNotNull(ownAccountUid)
        val subAccounts = usersApiClient.getCurrentAccountSubAccounts(SUB_ACCOUNTS_PAGE_SIZE).items
        return listOfNotNull(ownAccountUid) + subAccounts.map { it.uid }
    }

    open suspend fun requireListAccountUids(requested: UUID?): Array<String> {
        val reachable = resolveReachableAccountUids()
        if (reachable.isEmpty()) throw accessDenied(AccessAction.LIST)
        if (requested == null) return reachable.map { it.toString() }.toTypedArray()
        if (requested !in reachable) throw accessDenied(AccessAction.LIST)
        return arrayOf(requested.toString())
    }

    private suspend fun canReachAccount(accountUid: UUID?): Boolean = when {
        accountUid == null -> false
        userSecurityContext.hasAccountAdminPermission() && belongsToCurrentAccount(accountUid) -> true
        userSecurityContext.hasSubAccountsPermission() -> accountUid in resolveReachableAccountUids()
        else -> false
    }

    open suspend fun canManageEffectiveConfiguration(effective: EffectiveConfiguration): Boolean {
        if (userSecurityContext.hasRootPermission()) return true
        if (!userSecurityContext.hasAccountAdminPermission()) return false
        val callerAccountUid = userSecurityContext.getAccountUid() ?: return false
        val accountScopedSourceUids = listOfNotNull(effective.accountSourceUid, effective.userSourceUid)
        if (accountScopedSourceUids.isEmpty()) return false
        return configurationRepository.findByUidIn(accountScopedSourceUids.toSet())
            .any { it.accountUid == callerAccountUid }
    }

    open suspend fun requireListAccountScope(accountUid: UUID?): Array<String>? {
        if (userSecurityContext.hasRootPermission()) return accountUid?.let { arrayOf(it.toString()) }
        if (!userSecurityContext.hasAccountAdminPermission() && !userSecurityContext.hasSubAccountsPermission())
            throw accessDenied(AccessAction.LIST)
        return requireListAccountUids(accountUid)
    }

    private fun belongsToCurrentAccount(accountUid: UUID?): Boolean =
        accountUid == userSecurityContext.getAccountUid()

    private fun isCurrentUser(userUid: UUID): Boolean =
        userUid == userSecurityContext.getCurrentUserUid()

    private fun accessDenied(onAction: AccessAction, uid: UUID? = null): AccessDeniedException {
        val suffix = uid?.let { " config: $it" } ?: ""
        return AccessDeniedException("Insufficient permissions to ${onAction.value}$suffix")
    }
}
