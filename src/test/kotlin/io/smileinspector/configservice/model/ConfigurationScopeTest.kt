package io.smileinspector.configservice.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationType
import java.util.UUID

private val ACCOUNT_UID = UUID.fromString("00000000-0000-0000-0000-0000000000a1")
private val USER_UID = UUID.fromString("00000000-0000-0000-0000-0000000000b1")

class ConfigurationScopeTest : StringSpec({

    // scope.accountUid feeds `AND (:accountUid IS NULL OR account_uid = :accountUid)`, so a
    // non-null value on a user scope would silently narrow every user-scope lookup.
    "from drops the account uid when building a user scope" {
        val scope = ConfigurationScope.from(ConfigurationType.USER, ACCOUNT_UID, USER_UID)

        scope.type shouldBe ConfigurationType.USER
        scope.userUid shouldBe USER_UID
        scope.accountUid shouldBe null
    }

    "toScope drops the account uid for a user-scoped configuration row" {
        val scope = userConfiguration().toScope()

        scope.userUid shouldBe USER_UID
        scope.accountUid shouldBe null
    }

    "from drops the user uid when building an account scope" {
        val scope = ConfigurationScope.from(ConfigurationType.ACCOUNT, ACCOUNT_UID, USER_UID)

        scope.accountUid shouldBe ACCOUNT_UID
        scope.userUid shouldBe null
    }

    "from drops both uids when building the default scope" {
        val scope = ConfigurationScope.from(ConfigurationType.DEFAULT, ACCOUNT_UID, USER_UID)

        scope shouldBe ConfigurationScope.Default
        scope.accountUid shouldBe null
        scope.userUid shouldBe null
    }

    "from rejects an account scope without an account uid" {
        shouldThrow<IllegalArgumentException> {
            ConfigurationScope.from(ConfigurationType.ACCOUNT, null, null)
        }
    }

    "from rejects a user scope without a user uid" {
        shouldThrow<IllegalArgumentException> {
            ConfigurationScope.from(ConfigurationType.USER, ACCOUNT_UID, null)
        }
    }

    "constructing a scope carrying both uids is rejected" {
        shouldThrow<IllegalArgumentException> {
            ConfigurationScope(ConfigurationType.USER, accountUid = ACCOUNT_UID, userUid = USER_UID)
        }
        shouldThrow<IllegalArgumentException> {
            ConfigurationScope(ConfigurationType.ACCOUNT, accountUid = ACCOUNT_UID, userUid = USER_UID)
        }
        shouldThrow<IllegalArgumentException> {
            ConfigurationScope(ConfigurationType.DEFAULT, accountUid = ACCOUNT_UID)
        }
    }
})

private fun userConfiguration() = Configuration(
    version = intArrayOf(1, 0, 0, 0),
    appName = "test-app",
    type = ConfigurationType.USER,
    accountUid = ACCOUNT_UID,
    userUid = USER_UID,
    configName = "test-config",
    s3key = "configurations/test-app/1.0.0.0/user/$USER_UID/test-config",
    mimeType = "application/json",
    contentSha256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
)
