package io.smileinspector.configservice.service

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.client.UsersApiClient
import io.smileinspector.configservice.client.dto.AccountResponseDto
import io.smileinspector.configservice.client.dto.SubAccountsResponseDto
import io.smileinspector.configservice.client.dto.UserResponseDto
import io.smileinspector.configservice.exception.AccessDeniedException
import io.smileinspector.configservice.model.ConfigurationScope
import kotlinx.coroutines.runBlocking
import java.util.UUID

class AccessControlServiceTest : StringSpec({

    val currentUserUid = UUID.fromString("00000000-0000-0000-0000-000000000001")
    val currentAccountUid = UUID.fromString("00000000-0000-0000-0000-000000000002")
    val otherAccountUid = UUID.fromString("00000000-0000-0000-0000-0000000000aa")
    val otherUserUid = UUID.fromString("00000000-0000-0000-0000-0000000000bb")

    fun buildContext(root: Boolean = false, accountAdmin: Boolean = false, subAccounts: Boolean = false): UserSecurityContext =
        mockk<UserSecurityContext>().also {
            every { it.hasRootPermission() } returns root
            every { it.hasAccountAdminPermission() } returns accountAdmin
            every { it.hasSubAccountsPermission() } returns subAccounts
            every { it.getCurrentUserUid() } returns currentUserUid
            every { it.getAccountUid() } returns currentAccountUid
        }

    fun userInAccount(userUid: UUID, accountUid: UUID) = UserResponseDto(
        firstName = "T", lastName = "U", email = "t@t", accountUid = accountUid,
        accountName = "acct", username = "u", uid = userUid,
    )

    // --- requireViewDefaultConfigurations ---

    "requireViewDefaultConfigurations passes for root admin" {
        val service = AccessControlService(buildContext(root = true), mockk(), mockk(relaxed = true))
        service.requireViewDefaultConfigurations()
    }

    "requireViewDefaultConfigurations throws for non-root" {
        val service = AccessControlService(buildContext(root = false), mockk(), mockk(relaxed = true))
        shouldThrow<AccessDeniedException> { service.requireViewDefaultConfigurations() }
    }

    // --- DEFAULT scope ---

    "requireAccess for Default returns null and passes for root admin" {
        val service = AccessControlService(buildContext(root = true), mockk(), mockk(relaxed = true))
        runBlocking {
            val resolved = service.requireAccessAndResolveAccount(ConfigurationScope.Default, AccessAction.CREATE)
            resolved shouldBe null
        }
    }

    "requireAccess for Default throws for non-root" {
        val service = AccessControlService(buildContext(root = false, accountAdmin = true), mockk(), mockk(relaxed = true))
        shouldThrow<AccessDeniedException> {
            runBlocking {
                service.requireAccessAndResolveAccount(ConfigurationScope.Default, AccessAction.CREATE)
            }
        }
    }

    // --- ACCOUNT scope ---

    "requireAccess for Account returns accountUid for root admin with any account" {
        val service = AccessControlService(buildContext(root = true), mockk(), mockk(relaxed = true))
        runBlocking {
            val resolved = service.requireAccessAndResolveAccount(
                ConfigurationScope.account(otherAccountUid), AccessAction.CREATE,
            )
            resolved shouldBe otherAccountUid
        }
    }

    "requireAccess for Account returns accountUid for account admin with matching account" {
        val service = AccessControlService(buildContext(accountAdmin = true), mockk(), mockk(relaxed = true))
        runBlocking {
            val resolved = service.requireAccessAndResolveAccount(
                ConfigurationScope.account(currentAccountUid), AccessAction.CREATE,
            )
            resolved shouldBe currentAccountUid
        }
    }

    "requireAccess for Account throws for account admin with different account" {
        val service = AccessControlService(buildContext(accountAdmin = true), mockk(), mockk(relaxed = true))
        shouldThrow<AccessDeniedException> {
            runBlocking {
                service.requireAccessAndResolveAccount(
                    ConfigurationScope.account(otherAccountUid), AccessAction.CREATE,
                )
            }
        }
    }

    "requireAccess for Account returns accountUid for sub-accounts manager on a sub-account" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.getCurrentAccountSubAccounts(any()) } returns
            SubAccountsResponseDto(listOf(AccountResponseDto(otherAccountUid, "Sub")))
        val service = AccessControlService(buildContext(subAccounts = true), usersApi, mockk(relaxed = true))

        runBlocking {
            val resolved = service.requireAccessAndResolveAccount(
                ConfigurationScope.account(otherAccountUid), AccessAction.CREATE,
            )
            resolved shouldBe otherAccountUid
        }
    }

    "requireAccess for Account throws for sub-accounts manager on an unrelated account" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.getCurrentAccountSubAccounts(any()) } returns SubAccountsResponseDto()
        val service = AccessControlService(buildContext(subAccounts = true), usersApi, mockk(relaxed = true))

        shouldThrow<AccessDeniedException> {
            runBlocking {
                service.requireAccessAndResolveAccount(
                    ConfigurationScope.account(otherAccountUid), AccessAction.CREATE,
                )
            }
        }
    }

    "requireAccess for Account throws for regular user even with own account" {
        val service = AccessControlService(buildContext(), mockk(), mockk(relaxed = true))
        shouldThrow<AccessDeniedException> {
            runBlocking {
                service.requireAccessAndResolveAccount(
                    ConfigurationScope.account(currentAccountUid), AccessAction.CREATE,
                )
            }
        }
    }

    // --- USER scope: self ---

    "requireAccess for User self returns current accountUid without calling UMS" {
        val usersApi = mockk<UsersApiClient>()
        val service = AccessControlService(buildContext(), usersApi, mockk(relaxed = true))

        runBlocking {
            val resolved = service.requireAccessAndResolveAccount(
                ConfigurationScope.user(currentUserUid), AccessAction.CREATE,
            )
            resolved shouldBe currentAccountUid
        }
        coVerify(exactly = 0) { usersApi.fetchUser(any()) }
    }

    // --- USER scope: non-self ---

    "requireAccess for User non-self by root returns target accountUid (one UMS call)" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.fetchUser(otherUserUid) } returns userInAccount(otherUserUid, otherAccountUid)
        val service = AccessControlService(buildContext(root = true), usersApi, mockk(relaxed = true))

        runBlocking {
            val resolved = service.requireAccessAndResolveAccount(
                ConfigurationScope.user(otherUserUid), AccessAction.CREATE,
            )
            resolved shouldBe otherAccountUid
        }
        coVerify(exactly = 1) { usersApi.fetchUser(otherUserUid) }
    }

    "requireAccess for User non-self by account admin in same account returns target accountUid" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.fetchUser(otherUserUid) } returns userInAccount(otherUserUid, currentAccountUid)
        val service = AccessControlService(buildContext(accountAdmin = true), usersApi, mockk(relaxed = true))

        runBlocking {
            val resolved = service.requireAccessAndResolveAccount(
                ConfigurationScope.user(otherUserUid), AccessAction.CREATE,
            )
            resolved shouldBe currentAccountUid
        }
        coVerify(exactly = 1) { usersApi.fetchUser(otherUserUid) }
    }

    "requireAccess for User non-self by account admin in different account throws" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.fetchUser(otherUserUid) } returns userInAccount(otherUserUid, otherAccountUid)
        val service = AccessControlService(buildContext(accountAdmin = true), usersApi, mockk(relaxed = true))

        shouldThrow<AccessDeniedException> {
            runBlocking {
                service.requireAccessAndResolveAccount(
                    ConfigurationScope.user(otherUserUid), AccessAction.CREATE,
                )
            }
        }
    }

    "requireAccess for User non-self by regular user throws" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.fetchUser(otherUserUid) } returns userInAccount(otherUserUid, currentAccountUid)
        val service = AccessControlService(buildContext(), usersApi, mockk(relaxed = true))

        shouldThrow<AccessDeniedException> {
            runBlocking {
                service.requireAccessAndResolveAccount(
                    ConfigurationScope.user(otherUserUid), AccessAction.CREATE,
                )
            }
        }
    }

    // --- ConfigurationScope.from invariants ---

    "ConfigurationScope.from throws IllegalArgument when accountUid is null for ACCOUNT" {
        shouldThrow<IllegalArgumentException> {
            ConfigurationScope.from(
                io.smileinspector.configservice.entity.ConfigurationType.ACCOUNT,
                accountUid = null,
                userUid = null,
            )
        }
    }

    "ConfigurationScope.from throws IllegalArgument when userUid is null for USER" {
        shouldThrow<IllegalArgumentException> {
            ConfigurationScope.from(
                io.smileinspector.configservice.entity.ConfigurationType.USER,
                accountUid = null,
                userUid = null,
            )
        }
    }
})
