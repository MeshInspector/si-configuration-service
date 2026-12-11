package io.smileinspector.configservice.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.data.model.Page
import io.micronaut.data.model.Pageable
import io.micronaut.transaction.annotation.Transactional
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.dto.ConfigurationListResponseDto
import io.smileinspector.configservice.dto.ConfigurationResponseDto
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.exception.AccessDeniedException
import io.smileinspector.configservice.exception.ConfigurationAlreadyExistsException
import io.smileinspector.configservice.exception.ConfigurationNotFoundException
import io.smileinspector.configservice.exception.InvalidConfigurationSetMemberException
import io.smileinspector.configservice.model.ConfigVersion
import io.smileinspector.configservice.model.toScope
import io.smileinspector.configservice.repository.ConfigurationRepository
import io.smileinspector.configservice.service.effective.EffectiveConfigurationService
import jakarta.inject.Singleton
import java.util.UUID

private val logger = KotlinLogging.logger {}

@Singleton
open class ConfigurationService(
    private val repository: ConfigurationRepository,
    private val storageService: StorageService,
    private val userSecurityContext: UserSecurityContext,
    private val accessControlService: AccessControlService,
    private val effectiveConfigurationService: EffectiveConfigurationService,
) {

    @Transactional(readOnly = true)
    open suspend fun existsInDb(entity: Configuration): Boolean =
        findExactByEntity(entity) != null

    @Transactional
    open suspend fun saveConfiguration(entity: Configuration): ConfigurationResponseDto {
        if (findExactByEntity(entity) != null) {
            throw ConfigurationAlreadyExistsException(
                "Configuration already exists: ${entity.appName}, ${entity.configName}, ${entity.versionString}"
            )
        }
        repository.save(entity)
        return toResponseDto(entity)
    }

    @Transactional
    open suspend fun deleteConfiguration(entity: Configuration) {
        repository.delete(entity)
    }

    @Transactional(readOnly = true)
    open suspend fun findByUid(uid: UUID): Configuration =
        repository.findByUid(uid)
            ?: throw ConfigurationNotFoundException("Configuration not found: uid=$uid")

    @Transactional(readOnly = true)
    open suspend fun getByUid(uid: UUID): ConfigurationResponseDto = toReadableResponse(findByUid(uid))

    @Transactional(readOnly = true)
    open suspend fun findAllByUids(uids: Collection<UUID>): Map<UUID, Configuration> =
        if (uids.isEmpty()) emptyMap() else repository.findByUidIn(uids).associateBy { it.uid }

    open suspend fun toReadableResponse(entity: Configuration): ConfigurationResponseDto {
        accessControlService.requireAccessAndResolveAccount(entity.toScope(), AccessAction.READ, entity.uid)
        return toResponseDto(entity)
    }

    @Transactional
    open suspend fun deleteByUid(uid: UUID) {
        val entity = findByUid(uid)
        accessControlService.requireAccessAndResolveAccount(entity.toScope(), AccessAction.DELETE, uid)
        entity.configurationSetUid?.let {
            throw InvalidConfigurationSetMemberException(
                "Configuration $uid belongs to configuration set $it and is managed through it"
            )
        }
        effectiveConfigurationService.deleteBySourceUids(listOf(uid))
        repository.delete(entity)
        storageService.deleteQuietly(entity.s3key, "configuration uid=$uid")
    }

    @Transactional
    open suspend fun updateConfiguration(
        existing: Configuration,
        newS3Key: String,
        newContentSha256: String,
        newMimeType: String,
        modifiedByUid: UUID,
    ): Configuration {
        val entity = repository.findByUid(existing.uid)
            ?: throw ConfigurationNotFoundException("Configuration not found: uid=${existing.uid}")
        val updated = entity.copy(
            s3key = newS3Key,
            contentSha256 = newContentSha256,
            mimeType = newMimeType,
            modifiedByUid = modifiedByUid,
        )
        repository.update(updated)
        return updated
    }

    @Transactional(readOnly = true)
    open suspend fun listAll(
        type: ConfigurationType?,
        accountUid: UUID?,
        userUid: UUID?,
        versionMin: String?,
        versionMax: String?,
        searchTerm: String?,
        pageable: Pageable,
    ): ConfigurationListResponseDto {
        val filters = resolveListFilters(type, accountUid, userUid)
        val min = versionMin?.let { ConfigVersion.parseMin(it) }
        val max = versionMax?.let { ConfigVersion.parseMax(it) }

        val page = repository.findAllWithFilters(
            type = filters.type,
            accountUids = filters.accountUids,
            userUid = filters.userUid,
            versionMin = min?.toIntArray(),
            versionMax = max?.toIntArray(),
            searchTerm = searchTerm,
            pageable = pageable,
        )
        return ConfigurationListResponseDto.from(Page.of(page.content.map { toResponseDto(it) }, page.pageable, page.totalSize))
    }

    private suspend fun toResponseDto(entity: Configuration): ConfigurationResponseDto =
        ConfigurationResponseDto.from(entity, storageService.generatePresignedUrl(entity.s3key))

    private suspend fun resolveListFilters(
        type: ConfigurationType?,
        accountUid: UUID?,
        userUid: UUID?,
    ): ListFilters = when {
        userSecurityContext.hasRootPermission() ->
            ListFilters(type?.name, accountUid?.let { arrayOf(it.toString()) }, userUid)

        userSecurityContext.hasSubAccountsPermission() -> {
            if (type == ConfigurationType.DEFAULT)
                throw AccessDeniedException("Insufficient permissions to list default configurations")
            ListFilters(type?.name, accessControlService.requireListAccountUids(accountUid), userUid)
        }

        userSecurityContext.hasAccountAdminPermission() -> {
            if (type == ConfigurationType.DEFAULT)
                throw AccessDeniedException("Insufficient permissions to list default configurations")
            ListFilters(type?.name, arrayOf(userSecurityContext.getAccountUid().toString()), userUid)
        }

        else -> {
            if (type != null && type != ConfigurationType.USER)
                throw AccessDeniedException("Insufficient permissions to list ${type.value} configurations")
            ListFilters(ConfigurationType.USER.name, null, userSecurityContext.getCurrentUserUid())
        }
    }

    private data class ListFilters(val type: String?, val accountUids: Array<String>?, val userUid: UUID?)

    private suspend fun findExactByEntity(entity: Configuration): Configuration? {
        return repository.findExactByProps(
            appName = entity.appName,
            configName = entity.configName,
            type = entity.type,
            accountUid = entity.accountUid,
            userUid = entity.userUid,
            version = entity.version,
        )
    }
}
