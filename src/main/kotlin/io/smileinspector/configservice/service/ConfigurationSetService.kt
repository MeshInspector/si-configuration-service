package io.smileinspector.configservice.service

import io.micronaut.data.model.Pageable
import io.micronaut.transaction.annotation.Transactional
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.client.UsersApiClient
import io.smileinspector.configservice.client.dto.AccountUidsRequestDto
import io.smileinspector.configservice.client.dto.UserUidsRequestDto
import io.smileinspector.configservice.dto.ConfigurationResponseDto
import io.smileinspector.configservice.dto.ConfigurationSetAccountDto
import io.smileinspector.configservice.dto.ConfigurationSetListResponseDto
import io.smileinspector.configservice.dto.ConfigurationSetResponseDto
import io.smileinspector.configservice.dto.ConfigurationSetUserDto
import io.smileinspector.configservice.dto.CreateConfigurationSetRequestDto
import io.smileinspector.configservice.dto.UpdateConfigurationSetRequestDto
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationSet
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.exception.AccessDeniedException
import io.smileinspector.configservice.exception.ConfigurationSetAlreadyExistsException
import io.smileinspector.configservice.exception.ConfigurationSetNotFoundException
import io.smileinspector.configservice.model.ConfigVersion
import io.smileinspector.configservice.model.ConfigurationScope
import io.smileinspector.configservice.repository.ConfigurationRepository
import io.smileinspector.configservice.repository.ConfigurationSetRepository
import io.smileinspector.configservice.service.effective.EffectiveConfigurationService
import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.inject.Singleton
import java.util.UUID
import kotlinx.coroutines.CancellationException

private val logger = KotlinLogging.logger {}

fun ConfigurationSet.toScope(): ConfigurationScope =
    ConfigurationScope.from(type, accountUid, userUid)

@Singleton
open class ConfigurationSetService(
    private val repository: ConfigurationSetRepository,
    private val configurationRepository: ConfigurationRepository,
    private val storageService: StorageService,
    private val userSecurityContext: UserSecurityContext,
    private val accessControlService: AccessControlService,
    private val usersApiClient: UsersApiClient,
    private val effectiveConfigurationService: EffectiveConfigurationService,
) {

    @Transactional
    open suspend fun create(request: CreateConfigurationSetRequestDto): ConfigurationSetResponseDto {
        val scope = ConfigurationScope.from(request.type, request.accountUid, request.userUid)
        val resolvedAccountUid = accessControlService.requireAccessAndResolveAccount(scope, AccessAction.CREATE)
        val actor = userSecurityContext.getCurrentUserUid()

        val name = request.name.trim()
        val version = ConfigVersion.parse(request.version).toIntArray()
        val appNames = request.appNames.map { it.trim() }.toTypedArray()
        requireAppsNotTakenYet(scope.type, version, resolvedAccountUid, scope.userUid, appNames, excludedUid = null)

        val entity = ConfigurationSet(
            name = name,
            version = version,
            type = scope.type,
            accountUid = resolvedAccountUid,
            userUid = scope.userUid,
            appNames = appNames,
            createdByUid = actor,
            modifiedByUid = actor,
        )
        repository.save(entity)
        val users = resolveUsers(listOfNotNull(entity.userUid))
        val accounts = resolveAccounts(listOfNotNull(entity.accountUid))
        return ConfigurationSetResponseDto.from(entity, user = users[entity.userUid], account = accounts[entity.accountUid])
    }

    @Transactional(readOnly = true)
    open suspend fun getByUid(uid: UUID): ConfigurationSetResponseDto {
        val entity = findEntityByUid(uid)
        accessControlService.requireAccessAndResolveAccount(entity.toScope(), AccessAction.READ, uid)
        val members = configurationRepository.findByConfigurationSetUid(uid)
            .map { ConfigurationResponseDto.from(it, storageService.generatePresignedUrl(it.s3key)) }
        val users = resolveUsers(listOfNotNull(entity.userUid))
        val accounts = resolveAccounts(listOfNotNull(entity.accountUid))
        return ConfigurationSetResponseDto.from(entity, members, users[entity.userUid], accounts[entity.accountUid])
    }

    @Transactional(readOnly = true)
    open suspend fun list(
        type: ConfigurationType?,
        accountUid: UUID?,
        userUid: UUID?,
        versionMin: String?,
        versionMax: String?,
        searchTerm: String?,
        pageable: Pageable,
    ): ConfigurationSetListResponseDto {
        val filters = resolveListFilters(type, accountUid, userUid)
        val page = repository.findAllWithFilters(
            type = filters.type,
            accountUids = filters.accountUids,
            userUid = filters.userUid,
            versionMin = versionMin?.let { ConfigVersion.parseMin(it).toIntArray() },
            versionMax = versionMax?.let { ConfigVersion.parseMax(it).toIntArray() },
            searchTerm = searchTerm,
            pageable = pageable,
        )
        val users = resolveUsers(page.content.mapNotNull { it.userUid })
        val accounts = resolveAccounts(page.content.mapNotNull { it.accountUid })
        return ConfigurationSetListResponseDto(
            items = page.content.map {
                ConfigurationSetResponseDto.from(it, user = users[it.userUid], account = accounts[it.accountUid])
            },
            totalCount = page.totalSize,
            totalPages = page.totalPages,
            pageNumber = page.pageNumber,
            hasNext = page.hasNext(),
            hasPrev = page.hasPrevious(),
        )
    }

    @Transactional
    open suspend fun update(uid: UUID, request: UpdateConfigurationSetRequestDto): ConfigurationSetResponseDto {
        val entity = findEntityByUid(uid)
        accessControlService.requireAccessAndResolveAccount(entity.toScope(), AccessAction.UPDATE, uid)
        val appNames = request.appNames?.map { it.trim() }?.toTypedArray() ?: entity.appNames
        requireAppsNotTakenYet(entity.type, entity.version, entity.accountUid, entity.userUid, appNames, excludedUid = uid)
        val updated = entity.copy(
            name = request.name?.trim() ?: entity.name,
            appNames = appNames,
            modifiedByUid = userSecurityContext.getCurrentUserUid(),
        )
        val saved = repository.update(updated)

        val members = retainMembersForApps(uid, appNames.toSet())
            .map { ConfigurationResponseDto.from(it, storageService.generatePresignedUrl(it.s3key)) }
        val users = resolveUsers(listOfNotNull(saved.userUid))
        val accounts = resolveAccounts(listOfNotNull(saved.accountUid))
        return ConfigurationSetResponseDto.from(saved, members, users[saved.userUid], accounts[saved.accountUid])
    }

    private suspend fun requireAppsNotTakenYet(
        type: ConfigurationType,
        version: IntArray,
        accountUid: UUID?,
        userUid: UUID?,
        appNames: Array<String>,
        excludedUid: UUID?,
    ) {
        val taken = repository.findTargetingAnyApp(type, version, accountUid, userUid, appNames, excludedUid) ?: return
        val shared = taken.appNames.filter { it in appNames }
        throw ConfigurationSetAlreadyExistsException(
            "Configuration set '${taken.name}' already covers ${shared.joinToString()} " +
                "at version ${ConfigVersion.fromIntArray(version)}"
        )
    }

    /** A member targeting an app the set no longer covers would still be served for that app. */
    private suspend fun retainMembersForApps(setUid: UUID, appNames: Set<String>): List<Configuration> {
        val (kept, orphans) = configurationRepository.findByConfigurationSetUid(setUid)
            .partition { it.appName in appNames }
        if (orphans.isEmpty()) return kept

        effectiveConfigurationService.deleteBySourceUids(orphans.map { it.uid })
        configurationRepository.deleteAll(orphans)
        deleteStoredObjects(orphans, "set uid=$setUid")
        return kept
    }

    private suspend fun deleteStoredObjects(members: List<Configuration>, context: String) {
        members.forEach { storageService.deleteQuietly(it.s3key, context) }
    }

    @Transactional
    open suspend fun deleteMembersByConfigName(uid: UUID, configName: String) {
        val entity = findEntityByUid(uid)
        accessControlService.requireAccessAndResolveAccount(entity.toScope(), AccessAction.UPDATE, uid)

        val members = configurationRepository.findByConfigurationSetUid(uid)
            .filter { it.configName == configName }
        if (members.isEmpty()) return

        effectiveConfigurationService.deleteBySourceUids(members.map { it.uid })
        configurationRepository.deleteAll(members)
        deleteStoredObjects(members, "set uid=$uid configName=$configName")
    }

    @Transactional
    open suspend fun deleteByUid(uid: UUID) {
        val entity = findEntityByUid(uid)
        accessControlService.requireAccessAndResolveAccount(entity.toScope(), AccessAction.DELETE, uid)

        val members = configurationRepository.findByConfigurationSetUid(uid)
        effectiveConfigurationService.deleteBySourceUids(members.map { it.uid })

        repository.delete(entity)

        deleteStoredObjects(members, "set uid=$uid")
    }

    @Transactional(readOnly = true)
    open suspend fun findEntityByUid(uid: UUID): ConfigurationSet =
        repository.findByUid(uid)
            ?: throw ConfigurationSetNotFoundException("Configuration set not found: uid=$uid")

    private suspend fun resolveListFilters(
        type: ConfigurationType?,
        accountUid: UUID?,
        userUid: UUID?,
    ): ListFilters = when {
        userSecurityContext.hasRootPermission() -> ListFilters(type?.name, accountUid?.let { arrayOf(it.toString()) }, userUid)

        userSecurityContext.hasSubAccountsPermission() -> {
            if (type == ConfigurationType.DEFAULT)
                throw AccessDeniedException("Insufficient permissions to list default configuration sets")
            ListFilters(type?.name, accessControlService.requireListAccountUids(accountUid), userUid)
        }

        userSecurityContext.hasAccountAdminPermission() -> {
            if (type == ConfigurationType.DEFAULT)
                throw AccessDeniedException("Insufficient permissions to list default configuration sets")
            ListFilters(type?.name, arrayOf(userSecurityContext.getAccountUid().toString()), userUid)
        }

        else -> {
            if (type != null && type != ConfigurationType.USER)
                throw AccessDeniedException("Insufficient permissions to list ${type.value} configuration sets")
            ListFilters(ConfigurationType.USER.name, null, userSecurityContext.getCurrentUserUid())
        }
    }

    private data class ListFilters(val type: String?, val accountUids: Array<String>?, val userUid: UUID?)

    private suspend fun resolveAccounts(accountUids: List<UUID>): Map<UUID, ConfigurationSetAccountDto> {
        val distinct = accountUids.distinct()
        if (distinct.isEmpty()) return emptyMap()

        // return own account because of /v1/accounts/by-uids is ROOT_ADMIN only
        if (!userSecurityContext.hasRootPermission()) {
            val ownAccountUid = userSecurityContext.getAccountUid()
            val ownAccount = ConfigurationSetAccountDto(ownAccountUid, userSecurityContext.getAccountName())
            return distinct.filter { it == ownAccountUid }.associateWith { ownAccount }
        }

        return usersApiClient.getAccountsByUids(AccountUidsRequestDto(distinct))
            .items
            .associate { it.uid to ConfigurationSetAccountDto.from(it) }
    }

    private suspend fun resolveUsers(userUids: List<UUID>): Map<UUID, ConfigurationSetUserDto> {
        val distinct = userUids.distinct()
        if (distinct.isEmpty()) return emptyMap()
        return usersApiClient.getUsersByUids(UserUidsRequestDto(distinct))
            .items
            .associate { it.uid to ConfigurationSetUserDto.from(it) }
    }
}
