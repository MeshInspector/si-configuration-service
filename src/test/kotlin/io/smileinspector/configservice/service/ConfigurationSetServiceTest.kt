package io.smileinspector.configservice.service

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.data.model.Pageable
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.client.UsersApiClient
import io.smileinspector.configservice.client.dto.AccountResponseDto
import io.smileinspector.configservice.client.dto.AccountUidsResponseDto
import io.smileinspector.configservice.client.dto.SubAccountsResponseDto
import io.smileinspector.configservice.client.dto.UserResponseDto
import io.smileinspector.configservice.client.dto.UserUidsResponseDto
import io.smileinspector.configservice.dto.CreateConfigurationSetRequestDto
import io.smileinspector.configservice.entity.ConfigurationSet
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.exception.AccessDeniedException
import io.smileinspector.configservice.exception.ConfigurationSetAlreadyExistsException
import io.smileinspector.configservice.repository.ConfigurationRepository
import io.smileinspector.configservice.repository.ConfigurationSetRepository
import io.smileinspector.configservice.service.effective.EffectiveConfigurationService
import kotlinx.coroutines.runBlocking
import java.util.UUID

// Every ConfigurationSetsControllerTest case runs as the fixture's ROOT_ADMIN. These pin the
// other roles, which is where getting it wrong is a security bug rather than a 500.
class ConfigurationSetServiceTest : StringSpec({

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
            every { it.getAccountName() } returns "Own Account"
        }

    lateinit var usersApi: UsersApiClient
    lateinit var setRepository: ConfigurationSetRepository

    fun buildService(context: UserSecurityContext): ConfigurationSetService {
        usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.fetchUser(any()) } answers {
            UserResponseDto(
                firstName = "T", lastName = "U", email = "t@t", accountUid = otherAccountUid,
                accountName = "acct", username = "u", uid = firstArg(),
            )
        }
        coEvery { usersApi.getUsersByUids(any()) } returns UserUidsResponseDto()
        coEvery { usersApi.getAccountsByUids(any()) } returns AccountUidsResponseDto()
        val configurationRepository = mockk<ConfigurationRepository>(relaxed = true)
        setRepository = mockk<ConfigurationSetRepository>(relaxed = true)
        coEvery { setRepository.findTargetingAnyApp(any(), any(), any(), any(), any(), any()) } returns null
        return ConfigurationSetService(
            repository = setRepository,
            configurationRepository = configurationRepository,
            storageService = mockk(relaxed = true),
            userSecurityContext = context,
            accessControlService = AccessControlService(context, usersApi, configurationRepository),
            usersApiClient = usersApi,
            effectiveConfigurationService = mockk<EffectiveConfigurationService>(relaxed = true),
        )
    }

    fun request(
        type: ConfigurationType,
        accountUid: UUID? = null,
        userUid: UUID? = null,
    ) = CreateConfigurationSetRequestDto(
        name = "preset",
        version = "1.0.0.0",
        type = type,
        appNames = listOf("Application"),
        accountUid = accountUid,
        userUid = userUid,
    )

    "root admin can create a DEFAULT set" {
        val service = buildService(buildContext(root = true))

        val created = runBlocking { service.create(request(ConfigurationType.DEFAULT)) }

        created.type shouldBe "default"
    }

    "account admin gets its own account name without asking the root-only endpoint" {
        val service = buildService(buildContext(accountAdmin = true))

        val created = runBlocking { service.create(request(ConfigurationType.ACCOUNT, accountUid = currentAccountUid)) }

        created.account?.uid shouldBe currentAccountUid
        created.account?.name shouldBe "Own Account"
        coVerify(exactly = 0) { usersApi.getAccountsByUids(any()) }
    }

    "root admin resolves the account through the accounts endpoint" {
        val service = buildService(buildContext(root = true))

        runBlocking { service.create(request(ConfigurationType.ACCOUNT, accountUid = otherAccountUid)) }

        coVerify(exactly = 1) { usersApi.getAccountsByUids(any()) }
    }

    "account admin cannot create a DEFAULT set" {
        val service = buildService(buildContext(accountAdmin = true))

        shouldThrow<AccessDeniedException> {
            runBlocking { service.create(request(ConfigurationType.DEFAULT)) }
        }
    }

    "account admin cannot create a set for another account" {
        val service = buildService(buildContext(accountAdmin = true))

        shouldThrow<AccessDeniedException> {
            runBlocking { service.create(request(ConfigurationType.ACCOUNT, accountUid = otherAccountUid)) }
        }
    }

    "account admin can create a set for its own account" {
        val service = buildService(buildContext(accountAdmin = true))

        val created = runBlocking { service.create(request(ConfigurationType.ACCOUNT, accountUid = currentAccountUid)) }

        created.accountUid shouldBe currentAccountUid
    }

    "regular user cannot create a set for another user" {
        val service = buildService(buildContext())

        shouldThrow<AccessDeniedException> {
            runBlocking { service.create(request(ConfigurationType.USER, userUid = otherUserUid)) }
        }
    }

    "regular user can create a set for themselves" {
        val service = buildService(buildContext())

        val created = runBlocking { service.create(request(ConfigurationType.USER, userUid = currentUserUid)) }

        created.userUid shouldBe currentUserUid
    }

    "regular user cannot list anything but their own sets" {
        val service = buildService(buildContext())

        shouldThrow<AccessDeniedException> {
            runBlocking { service.list(
                type = ConfigurationType.ACCOUNT, accountUid = null, userUid = null,
                versionMin = null, versionMax = null, searchTerm = null,
                pageable = Pageable.from(0, 10),
            ) }
        }
    }

    "account admin cannot list DEFAULT sets" {
        val service = buildService(buildContext(accountAdmin = true))

        shouldThrow<AccessDeniedException> {
            runBlocking { service.list(
                type = ConfigurationType.DEFAULT, accountUid = null, userUid = null,
                versionMin = null, versionMax = null, searchTerm = null,
                pageable = Pageable.from(0, 10),
            ) }
        }
    }

    "a set cannot cover an app another set already covers at the same scope and version" {
        val service = buildService(buildContext(accountAdmin = true))
        val actor = UUID.randomUUID()
        coEvery { setRepository.findTargetingAnyApp(any(), any(), any(), any(), any(), any()) } returns ConfigurationSet(
            name = "Brand A",
            version = intArrayOf(1, 0, 0, 0),
            type = ConfigurationType.ACCOUNT,
            accountUid = currentAccountUid,
            appNames = arrayOf("Application"),
            createdByUid = actor,
            modifiedByUid = actor,
        )

        shouldThrow<ConfigurationSetAlreadyExistsException> {
            runBlocking { service.create(request(ConfigurationType.ACCOUNT, accountUid = currentAccountUid)) }
        }
    }

    "sub-accounts manager lists their own account together with its sub-accounts" {
        val service = buildService(buildContext(subAccounts = true))
        coEvery { usersApi.getCurrentAccountSubAccounts(any()) } returns
            SubAccountsResponseDto(listOf(AccountResponseDto(otherAccountUid, "Sub")))

        runBlocking { service.list(
            type = null, accountUid = null, userUid = null,
            versionMin = null, versionMax = null, searchTerm = null,
            pageable = Pageable.from(0, 10),
        ) }

        coVerify {
            setRepository.findAllWithFilters(
                type = null,
                accountUids = arrayOf("$currentAccountUid", "$otherAccountUid"),
                userUid = null,
                versionMin = null,
                versionMax = null,
                searchTerm = null,
                pageable = any(),
            )
        }
    }

    "sub-accounts manager cannot list an account outside their reach" {
        val service = buildService(buildContext(subAccounts = true))
        coEvery { usersApi.getCurrentAccountSubAccounts(any()) } returns SubAccountsResponseDto()

        shouldThrow<AccessDeniedException> {
            runBlocking { service.list(
                type = null, accountUid = otherAccountUid, userUid = null,
                versionMin = null, versionMax = null, searchTerm = null,
                pageable = Pageable.from(0, 10),
            ) }
        }
    }
})
