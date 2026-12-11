package io.smileinspector.configservice.service.effective

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.micronaut.data.model.Page
import io.micronaut.data.model.Pageable
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.client.UsersApiClient
import io.smileinspector.configservice.client.dto.AccountResponseDto
import io.smileinspector.configservice.client.dto.SubAccountsResponseDto
import io.smileinspector.configservice.client.dto.UserResponseDto
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.entity.EffectiveConfiguration
import io.smileinspector.configservice.exception.AccessDeniedException
import io.smileinspector.configservice.model.ConfigVersion
import io.smileinspector.configservice.repository.ConfigurationRepository
import io.smileinspector.configservice.repository.EffectiveConfigurationRepository
import io.smileinspector.configservice.service.AccessControlService
import io.smileinspector.configservice.service.StorageService
import io.smileinspector.configservice.service.validation.JsonConfigurationContentValidator
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.util.UUID

class EffectiveConfigurationServiceTest : StringSpec({

    val currentUserUid = UUID.fromString("00000000-0000-0000-0000-000000000001")
    val currentAccountUid = UUID.fromString("00000000-0000-0000-0000-000000000002")
    val otherAccountUid = UUID.fromString("00000000-0000-0000-0000-0000000000aa")
    val otherUserUid = UUID.fromString("00000000-0000-0000-0000-0000000000bb")
    val appName = "testApp"
    val configName = "testConfig"
    val maxVersion = "1.0.0.0"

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

    fun configuration(type: ConfigurationType, accountUid: UUID? = null, userUid: UUID? = null): Configuration {
        val parsed = ConfigVersion.parse(maxVersion)
        return Configuration(
            id = 1,
            uid = UUID.randomUUID(),
            version = parsed.toIntArray(),
            appName = appName,
            type = type,
            accountUid = accountUid,
            userUid = userUid,
            configName = configName,
            s3key = "configurations/$appName/$maxVersion/${type.value}/$configName",
            // Binary mime keeps the resolver on the direct-override branch, which reads no S3.
            mimeType = "application/octet-stream",
            contentSha256 = "sha",
            createdAt = Instant.parse("2026-01-01T00:00:00Z"),
            modifiedAt = Instant.parse("2026-01-01T00:00:00Z"),
            createdByUid = currentUserUid,
            modifiedByUid = currentUserUid,
        )
    }

    fun buildService(
        context: UserSecurityContext,
        usersApi: UsersApiClient,
        repository: ConfigurationRepository,
    ): EffectiveConfigurationService {
        val storageService = mockk<StorageService>(relaxed = true)
        coEvery { storageService.generatePresignedUrl(any()) } returns "https://example/url"
        val access = AccessControlService(context, usersApi, repository)
        // The relaxed mock accepts the async `upsertByKey` call without further setup —
        // `getEffective` returns the response from the resolved candidates, not from a stored row.
        val effectiveRepository = mockk<EffectiveConfigurationRepository>(relaxed = true)
        return EffectiveConfigurationService(
            repository = repository,
            effectiveRepository = effectiveRepository,
            userSecurityContext = context,
            accessControlService = access,
            storageService = storageService,
            backgroundTaskManager = mockk(relaxed = true),
            resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator()),
        )
    }

    "self-view without userUid does not call UMS and uses current accountUid" {
        val usersApi = mockk<UsersApiClient>()
        val repository = mockk<ConfigurationRepository>()
        coEvery {
            repository.findBestVersion(appName, configName, any(), any(), any(), any())
        } answers { null }
        coEvery {
            repository.findBestVersion(appName, configName, ConfigurationType.USER, any(), null, currentUserUid)
        } returns configuration(ConfigurationType.USER, userUid = currentUserUid)

        val service = buildService(buildContext(), usersApi, repository)

        runBlocking {
            val response = service.getEffective(appName, configName, maxVersion, requestedUserUid = null)
            response.sources.single().userUid shouldBe currentUserUid
        }
        coVerify(exactly = 0) { usersApi.fetchUser(any()) }
    }

    "self-view with explicit self userUid does not call UMS" {
        val usersApi = mockk<UsersApiClient>()
        val repository = mockk<ConfigurationRepository>()
        coEvery {
            repository.findBestVersion(appName, configName, any(), any(), any(), any())
        } answers { null }
        coEvery {
            repository.findBestVersion(appName, configName, ConfigurationType.DEFAULT, any(), null, null)
        } returns configuration(ConfigurationType.DEFAULT)

        val service = buildService(buildContext(), usersApi, repository)

        runBlocking { service.getEffective(appName, configName, maxVersion, requestedUserUid = currentUserUid) }
        coVerify(exactly = 0) { usersApi.fetchUser(any()) }
    }

    "regular user cannot view another user's effective config" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.fetchUser(otherUserUid) } returns userInAccount(otherUserUid, currentAccountUid)
        val repository = mockk<ConfigurationRepository>(relaxed = true)
        val service = buildService(buildContext(), usersApi, repository)

        shouldThrow<AccessDeniedException> {
            runBlocking { service.getEffective(appName, configName, maxVersion, requestedUserUid = otherUserUid) }
        }
    }

    "account admin can view user from same account" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.fetchUser(otherUserUid) } returns userInAccount(otherUserUid, currentAccountUid)
        val repository = mockk<ConfigurationRepository>()
        coEvery {
            repository.findBestVersion(appName, configName, any(), any(), any(), any())
        } answers { null }
        coEvery {
            repository.findBestVersion(appName, configName, ConfigurationType.USER, any(), null, otherUserUid)
        } returns configuration(ConfigurationType.USER, userUid = otherUserUid)

        val service = buildService(buildContext(accountAdmin = true), usersApi, repository)

        runBlocking { service.getEffective(appName, configName, maxVersion, requestedUserUid = otherUserUid) }
        coVerify(exactly = 1) { usersApi.fetchUser(otherUserUid) }
    }

    "account admin cannot view user from a different account" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.fetchUser(otherUserUid) } returns userInAccount(otherUserUid, otherAccountUid)
        val repository = mockk<ConfigurationRepository>(relaxed = true)
        val service = buildService(buildContext(accountAdmin = true), usersApi, repository)

        shouldThrow<AccessDeniedException> {
            runBlocking { service.getEffective(appName, configName, maxVersion, requestedUserUid = otherUserUid) }
        }
    }

    "root admin can view any user" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.fetchUser(otherUserUid) } returns userInAccount(otherUserUid, otherAccountUid)
        val repository = mockk<ConfigurationRepository>()
        coEvery {
            repository.findBestVersion(appName, configName, any(), any(), any(), any())
        } answers { null }
        coEvery {
            repository.findBestVersion(appName, configName, ConfigurationType.USER, any(), null, otherUserUid)
        } returns configuration(ConfigurationType.USER, userUid = otherUserUid)

        val service = buildService(buildContext(root = true), usersApi, repository)

        runBlocking { service.getEffective(appName, configName, maxVersion, requestedUserUid = otherUserUid) }
        coVerify(exactly = 1) { usersApi.fetchUser(otherUserUid) }
    }

    "account scope is queried with target's accountUid, not caller's" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.fetchUser(otherUserUid) } returns userInAccount(otherUserUid, otherAccountUid)
        val repository = mockk<ConfigurationRepository>()
        val queriedAccountUids = mutableListOf<UUID?>()
        coEvery {
            repository.findBestVersion(appName, configName, any(), any(), any(), any())
        } answers {
            // findBestVersion(appName, configName, type, maxVersion, accountUid, userUid)
            val type = arg<ConfigurationType>(2)
            val accountUid = arg<UUID?>(4)
            if (type == ConfigurationType.ACCOUNT) queriedAccountUids += accountUid
            if (type == ConfigurationType.USER) configuration(ConfigurationType.USER, userUid = otherUserUid) else null
        }

        val service = buildService(buildContext(root = true), usersApi, repository)

        runBlocking { service.getEffective(appName, configName, maxVersion, requestedUserUid = otherUserUid) }

        queriedAccountUids shouldBe listOf(otherAccountUid)
    }

    // ---- list() account-scope guard ----

    /** Builds a service wired for `list()` calls; captures the account filter passed to the repo. */
    fun listScopeFixture(
        context: UserSecurityContext,
        usersApi: UsersApiClient = mockk(relaxed = true),
    ): Triple<EffectiveConfigurationService, EffectiveConfigurationRepository, () -> Array<String>?> {
        val effectiveRepository = mockk<EffectiveConfigurationRepository>()
        val emptyPage = mockk<Page<EffectiveConfiguration>>(relaxed = true).also {
            every { it.content } returns emptyList()
            every { it.totalSize } returns 0L
            every { it.totalPages } returns 0
            every { it.pageNumber } returns 0
            every { it.hasNext() } returns false
            every { it.hasPrevious() } returns false
        }
        var capturedAccountUids: Array<String>? = null
        coEvery {
            effectiveRepository.findAllWithFilters(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any()
            )
        } answers {
            capturedAccountUids = invocation.args[4] as Array<String>?
            emptyPage
        }
        val storage = mockk<StorageService>(relaxed = true)
        coEvery { storage.generatePresignedUrl(any()) } returns "https://example/url"
        val service = EffectiveConfigurationService(
            repository = mockk(relaxed = true),
            effectiveRepository = effectiveRepository,
            userSecurityContext = context,
            accessControlService = AccessControlService(context, usersApi, mockk(relaxed = true)),
            storageService = storage,
            backgroundTaskManager = mockk(relaxed = true),
            resolver = mockk(relaxed = true),
        )
        return Triple(service, effectiveRepository, { capturedAccountUids })
    }

    "list as ROOT_ADMIN forwards caller-supplied accountUid untouched" {
        val (service, _, captured) = listScopeFixture(buildContext(root = true))
        runBlocking {
            service.list(
                EffectiveConfigurationListFilters(accountUid = otherAccountUid),
                Pageable.from(0, 20),
            )
        }
        captured()?.toList() shouldBe listOf(otherAccountUid.toString())
    }

    "list as ROOT_ADMIN forwards null when no accountUid supplied (sees everything)" {
        val (service, _, captured) = listScopeFixture(buildContext(root = true))
        runBlocking {
            service.list(EffectiveConfigurationListFilters(), Pageable.from(0, 20))
        }
        captured() shouldBe null
    }

    "list as ACCOUNT_ADMIN forces caller's accountUid when none supplied" {
        val (service, _, captured) = listScopeFixture(buildContext(accountAdmin = true))
        runBlocking {
            service.list(EffectiveConfigurationListFilters(), Pageable.from(0, 20))
        }
        captured()?.toList() shouldBe listOf(currentAccountUid.toString())
    }

    "list as ACCOUNT_ADMIN allows accountUid matching caller's account" {
        val (service, _, captured) = listScopeFixture(buildContext(accountAdmin = true))
        runBlocking {
            service.list(
                EffectiveConfigurationListFilters(accountUid = currentAccountUid),
                Pageable.from(0, 20),
            )
        }
        captured()?.toList() shouldBe listOf(currentAccountUid.toString())
    }

    "list as ACCOUNT_ADMIN rejects accountUid for a different account" {
        val (service, _, _) = listScopeFixture(buildContext(accountAdmin = true))
        shouldThrow<AccessDeniedException> {
            runBlocking {
                service.list(
                    EffectiveConfigurationListFilters(accountUid = otherAccountUid),
                    Pageable.from(0, 20),
                )
            }
        }
    }

    "list as sub-accounts manager spans their own account and its sub-accounts" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.getCurrentAccountSubAccounts(any()) } returns
            SubAccountsResponseDto(listOf(AccountResponseDto(otherAccountUid, "Sub")))
        val (service, _, captured) = listScopeFixture(buildContext(subAccounts = true), usersApi)

        runBlocking {
            service.list(EffectiveConfigurationListFilters(), Pageable.from(0, 20))
        }

        captured()?.toList() shouldBe listOf("$currentAccountUid", "$otherAccountUid")
    }

    "list as sub-accounts manager rejects an account outside their reach" {
        val usersApi = mockk<UsersApiClient>()
        coEvery { usersApi.getCurrentAccountSubAccounts(any()) } returns SubAccountsResponseDto()
        val (service, _, _) = listScopeFixture(buildContext(subAccounts = true), usersApi)

        shouldThrow<AccessDeniedException> {
            runBlocking {
                service.list(
                    EffectiveConfigurationListFilters(accountUid = otherAccountUid),
                    Pageable.from(0, 20),
                )
            }
        }
    }

    "list as non-admin (no root, no account-admin) is rejected" {
        val (service, _, _) = listScopeFixture(buildContext(root = false, accountAdmin = false))
        shouldThrow<AccessDeniedException> {
            runBlocking {
                service.list(EffectiveConfigurationListFilters(), Pageable.from(0, 20))
            }
        }
    }

    // ---- getByUid / deleteByUid access control ----

    fun effectiveConfigurationRow(accountSourceUid: UUID? = null): EffectiveConfiguration = EffectiveConfiguration(
        strategy = "json-merge",
        strategyVersion = 1,
        appName = appName,
        configName = configName,
        objectKey = "effective-configurations/json-merge/v1/$appName/$configName/abc.json",
        mimeType = "application/json",
        contentSha256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        resolvedVersion = intArrayOf(1, 0, 0, 0),
        requestedMaxVersion = intArrayOf(1, 0, 0, 0),
        accountSourceUid = accountSourceUid,
    )

    /**
     * Wires an effective row whose ACCOUNT source belongs to [sourceAccountUid]. ACCOUNT_ADMIN
     * visibility is decided by [io.smileinspector.configservice.service.effective.EffectiveConfigurationService.findVisibleByUid]
     * via JOIN to configurations.account_uid.
     */
    fun byUidFixture(
        context: UserSecurityContext,
        sourceAccountUid: UUID,
    ): EffectiveConfigurationService {
        val accountSourceUid = UUID.randomUUID()
        val effectiveRepository = mockk<EffectiveConfigurationRepository>(relaxed = true)
        coEvery {
            effectiveRepository.findByUid(any())
        } returns effectiveConfigurationRow(accountSourceUid = accountSourceUid)
        val configurationRepository = mockk<ConfigurationRepository>(relaxed = true)
        coEvery {
            configurationRepository.findByUidIn(any())
        } returns listOf(configuration(ConfigurationType.ACCOUNT, accountUid = sourceAccountUid))
        val storage = mockk<StorageService>(relaxed = true)
        coEvery { storage.generatePresignedUrl(any()) } returns "https://example/url"
        return EffectiveConfigurationService(
            repository = configurationRepository,
            effectiveRepository = effectiveRepository,
            userSecurityContext = context,
            accessControlService = AccessControlService(context, mockk(relaxed = true), configurationRepository),
            storageService = storage,
            backgroundTaskManager = mockk(relaxed = true),
            resolver = mockk(relaxed = true),
        )
    }

    "getByUid as ROOT_ADMIN sees a row from any account" {
        val service = byUidFixture(buildContext(root = true), sourceAccountUid = otherAccountUid)
        runBlocking { service.getByUid(UUID.randomUUID()) }
        // Should not throw — ROOT_ADMIN bypasses account scoping.
    }

    "getByUid as ACCOUNT_ADMIN returns 404 (ConfigurationNotFoundException) for a row in another account" {
        val service = byUidFixture(buildContext(accountAdmin = true), sourceAccountUid = otherAccountUid)
        val notFound = shouldThrow<io.smileinspector.configservice.exception.ConfigurationNotFoundException> {
            runBlocking { service.getByUid(UUID.randomUUID()) }
        }
        notFound.message!! shouldContain "uid="
    }

    "getByUid as ACCOUNT_ADMIN succeeds for a row in their own account" {
        val service = byUidFixture(buildContext(accountAdmin = true), sourceAccountUid = currentAccountUid)
        runBlocking { service.getByUid(UUID.randomUUID()) }
    }

    "deleteByUid as ACCOUNT_ADMIN returns 404 for a row in another account" {
        val service = byUidFixture(buildContext(accountAdmin = true), sourceAccountUid = otherAccountUid)
        shouldThrow<io.smileinspector.configservice.exception.ConfigurationNotFoundException> {
            runBlocking { service.deleteByUid(UUID.randomUUID()) }
        }
    }

    "deleteByUid as non-admin is rejected" {
        val service = byUidFixture(buildContext(root = false, accountAdmin = false), sourceAccountUid = currentAccountUid)
        shouldThrow<io.smileinspector.configservice.exception.ConfigurationNotFoundException> {
            runBlocking { service.deleteByUid(UUID.randomUUID()) }
        }
    }

    /** Pure DEFAULT effective row: no account_source_uid, no user_source_uid. ROOT-only visibility. */
    fun pureDefaultFixture(context: UserSecurityContext): EffectiveConfigurationService {
        val effectiveRepository = mockk<EffectiveConfigurationRepository>(relaxed = true)
        coEvery { effectiveRepository.findByUid(any()) } returns effectiveConfigurationRow()
        val configurationRepository = mockk<ConfigurationRepository>(relaxed = true)
        val storage = mockk<StorageService>(relaxed = true)
        coEvery { storage.generatePresignedUrl(any()) } returns "https://example/url"
        return EffectiveConfigurationService(
            repository = configurationRepository,
            effectiveRepository = effectiveRepository,
            userSecurityContext = context,
            accessControlService = AccessControlService(context, mockk(relaxed = true), configurationRepository),
            storageService = storage,
            backgroundTaskManager = mockk(relaxed = true),
            resolver = mockk(relaxed = true),
        )
    }

    "getByUid as ROOT_ADMIN sees pure DEFAULT row" {
        val service = pureDefaultFixture(buildContext(root = true))
        runBlocking { service.getByUid(UUID.randomUUID()) }
    }

    "getByUid as ACCOUNT_ADMIN returns 404 for pure DEFAULT row (ROOT-only)" {
        val service = pureDefaultFixture(buildContext(accountAdmin = true))
        shouldThrow<io.smileinspector.configservice.exception.ConfigurationNotFoundException> {
            runBlocking { service.getByUid(UUID.randomUUID()) }
        }
    }
})
