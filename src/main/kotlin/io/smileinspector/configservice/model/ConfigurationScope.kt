package io.smileinspector.configservice.model

import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationType
import java.util.UUID

fun Configuration.toScope(): ConfigurationScope =
    ConfigurationScope.from(type, accountUid, userUid)

/**
 * Only the uid belonging to [type] is populated. A USER-scoped `Configuration` row carries both
 * `account_uid` and `user_uid`, so [from] drops the account uid — keeping it would add an
 * `account_uid = ?` predicate to every scope-filtered query.
 */
data class ConfigurationScope(
    val type: ConfigurationType,
    val accountUid: UUID? = null,
    val userUid: UUID? = null,
) {
    init {
        when (type) {
            ConfigurationType.DEFAULT -> require(accountUid == null && userUid == null) {
                "DEFAULT configuration takes no accountUid or userUid"
            }

            ConfigurationType.ACCOUNT -> {
                requireNotNull(accountUid) { "accountUid is required for ACCOUNT configuration" }
                require(userUid == null) { "ACCOUNT configuration takes no userUid" }
            }

            ConfigurationType.USER -> {
                requireNotNull(userUid) { "userUid is required for USER configuration" }
                require(accountUid == null) { "USER configuration takes no accountUid" }
            }
        }
    }

    companion object {
        val Default = ConfigurationScope(ConfigurationType.DEFAULT)

        fun account(uid: UUID) = ConfigurationScope(ConfigurationType.ACCOUNT, accountUid = uid)

        fun user(uid: UUID) = ConfigurationScope(ConfigurationType.USER, userUid = uid)

        fun from(type: ConfigurationType, accountUid: UUID?, userUid: UUID?): ConfigurationScope = when (type) {
            ConfigurationType.DEFAULT -> Default
            ConfigurationType.ACCOUNT -> account(
                requireNotNull(accountUid) { "accountUid is required for ACCOUNT configuration" }
            )

            ConfigurationType.USER -> user(
                requireNotNull(userUid) { "userUid is required for USER configuration" }
            )
        }
    }
}
