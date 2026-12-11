package io.smileinspector.configservice.service.effective

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.data.model.Page
import io.micronaut.data.model.Pageable
import io.micronaut.transaction.annotation.Transactional
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.controller.internal.withDefaultRequestedMaxVersionDesc
import io.smileinspector.configservice.dto.DeleteResponseDto
import io.smileinspector.configservice.dto.DeleteStatusDto
import io.smileinspector.configservice.dto.EffectiveConfigurationListResponseDto
import io.smileinspector.configservice.dto.EffectiveConfigurationResponse
import io.smileinspector.configservice.dto.EffectiveConfigurationSourceDto
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.entity.EffectiveConfiguration
import io.smileinspector.configservice.exception.ConfigurationNotFoundException
import io.smileinspector.configservice.model.ConfigVersion
import io.smileinspector.configservice.model.ConfigurationScope
import io.smileinspector.configservice.repository.ConfigurationRepository
import io.smileinspector.configservice.repository.EffectiveConfigurationRepository
import io.smileinspector.configservice.service.AccessAction
import io.smileinspector.configservice.service.AccessControlService
import io.smileinspector.configservice.service.BackgroundTaskManager
import io.smileinspector.configservice.service.StorageService
import io.smileinspector.configservice.util.withIoAndMdc
import jakarta.inject.Singleton
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.supervisorScope

private val logger = KotlinLogging.logger {}

@Singleton
open class EffectiveConfigurationService(
    private val repository: ConfigurationRepository,
    private val effectiveRepository: EffectiveConfigurationRepository,
    private val userSecurityContext: UserSecurityContext,
    private val accessControlService: AccessControlService,
    private val storageService: StorageService,
    private val backgroundTaskManager: BackgroundTaskManager,
    private val resolver: EffectiveConfigurationResolver,
) {

    open suspend fun getEffective(
        appName: String,
        configName: String,
        maxVersion: String,
        requestedUserUid: UUID?,
    ): EffectiveConfigurationResponse {
        val version = ConfigVersion.parse(maxVersion)
        return getEffective(appName, configName, version, resolveTarget(requestedUserUid))
    }

    open suspend fun resolveTarget(requestedUserUid: UUID?): EffectiveTarget {
        val targetUserUid = requestedUserUid ?: userSecurityContext.getCurrentUserUid()
        val targetAccountUid = checkNotNull(
            accessControlService.requireAccessAndResolveAccount(
                scope = ConfigurationScope.user(targetUserUid),
                action = AccessAction.READ,
            )
        ) { "AccessControlService returned null accountUid for User scope (userUid=$targetUserUid)" }
        return EffectiveTarget(targetUserUid, targetAccountUid)
    }

    open suspend fun getEffective(
        appName: String,
        configName: String,
        version: ConfigVersion,
        target: EffectiveTarget,
    ): EffectiveConfigurationResponse {
        val sources = resolveSources(appName, configName, version, target.userUid, target.accountUid)
        if (sources.isEmpty()) {
            throw ConfigurationNotFoundException("Configuration not found: $appName, $configName, $version")
        }

        val resolved = resolver.resolve(appName, configName, sources)

        backgroundTaskManager.runBackground {
            saveEffectiveConfiguration(resolved, requestedMaxVersion = version)
        }

        return toResponse(resolved)
    }

    open suspend fun list(
        filters: EffectiveConfigurationListFilters,
        pageable: Pageable,
    ): EffectiveConfigurationListResponseDto {
        val effectiveAccountFilter = accessControlService.requireListAccountScope(filters.accountUid)
        val requestedMin = filters.requestedMaxVersionMin?.let { ConfigVersion.parseMin(it) }
        val requestedMax = filters.requestedMaxVersionMax?.let { ConfigVersion.parseMax(it) }

        val effectivePageable = withDefaultRequestedMaxVersionDesc(pageable)

        val page = effectiveRepository.findAllWithFilters(
            strategy = filters.strategy,
            appName = filters.appName,
            configName = filters.configName,
            userUid = filters.userUid,
            accountUids = effectiveAccountFilter,
            sourceUid = filters.sourceUid,
            requestedMin = requestedMin?.toIntArray(),
            requestedMax = requestedMax?.toIntArray(),
            searchTerm = filters.searchTerm,
            pageable = effectivePageable,
        )

        val sourceUids = page.content.flatMap { it.sourceUids }.toSet()
        val sources = if (sourceUids.isEmpty()) emptyList() else repository.findByUidIn(sourceUids)

        val sourcesByUid = sources.associateBy { it.uid }
        return EffectiveConfigurationListResponseDto.from(Page.of(page.content.map { toResponse(it, sourcesByUid) }, page.pageable, page.totalSize))
    }

    @Transactional(readOnly = true)
    open suspend fun getByUid(uid: UUID): EffectiveConfigurationResponse {
        val effectiveConfiguration = findManageableByUid(uid)
        val sourceConfigurations = if (effectiveConfiguration.sourceUids.isEmpty()) emptyList()
            else repository.findByUidIn(effectiveConfiguration.sourceUids.toSet())
        return toResponse(effectiveConfiguration, sourceConfigurations.associateBy { it.uid })
    }

    private suspend fun toResponse(resolved: ResolvedEffectiveConfiguration): EffectiveConfigurationResponse =
        EffectiveConfigurationResponse(
            appName = resolved.appName,
            configName = resolved.configName,
            type = resolved.type,
            version = resolved.version,
            mimeType = resolved.mimeType,
            strategy = resolved.strategy,
            strategyVersion = resolved.strategyVersion,
            downloadUrl = storageService.generatePresignedUrl(resolved.objectKey),
            checksum = resolved.checksum,
            sources = resolved.sources.map(EffectiveConfigurationSourceDto::from),
        )

    private suspend fun toResponse(
        effective: EffectiveConfiguration,
        sourcesByUid: Map<UUID, Configuration>,
    ): EffectiveConfigurationResponse {
        val orderedSources = effective.sourceUids.mapNotNull(sourcesByUid::get)
        return EffectiveConfigurationResponse(
            uid = effective.uid,
            appName = effective.appName,
            configName = effective.configName,
            // `version` is the stored winning-source version (immutable). `type` is derived from
            // the live source row (may be empty if all sources were FK-nulled).
            type = orderedSources.lastOrNull()?.type?.value.orEmpty(),
            version = effective.resolvedConfigVersion.toString(),
            mimeType = effective.mimeType,
            strategy = effective.strategy,
            strategyVersion = effective.strategyVersion,
            downloadUrl = storageService.generatePresignedUrl(effective.objectKey),
            checksum = effective.contentSha256,
            sources = orderedSources.map(EffectiveConfigurationSourceDto::from),
            createdAt = effective.createdAt,
            modifiedAt = effective.modifiedAt,
            requestedMaxVersion = effective.requestedMaxConfigVersion.toString(),
        )
    }

    @Transactional
    open suspend fun deleteByUid(uid: UUID) {
        val effectiveConfiguration = findManageableByUid(uid)
        effectiveRepository.delete(effectiveConfiguration)
        deleteMergedObjects(listOf(effectiveConfiguration))
    }

    private suspend fun deleteMergedObjects(effectiveConfigurations: Collection<EffectiveConfiguration>) {
        effectiveConfigurations
            .filter { it.strategy == "json-merge" }
            .forEach {
                resolver.forgetMergedObject(it.objectKey)
                storageService.deleteQuietly(it.objectKey, "effective uid=${it.uid}")
            }
    }

    /** Returns the row if caller can see it; otherwise 404 (no existence leak across accounts). */
    private suspend fun findManageableByUid(uid: UUID): EffectiveConfiguration {
        val notFound = { ConfigurationNotFoundException("Effective configuration not found: uid=$uid") }
        val effectiveConfiguration = effectiveRepository.findByUid(uid)
            ?: throw notFound()
        if (!accessControlService.canManageEffectiveConfiguration(effectiveConfiguration))
            throw notFound()
        return effectiveConfiguration
    }

    @Transactional
    open suspend fun deleteBySourceUids(sourceUids: Collection<UUID>): Int {
        if (sourceUids.isEmpty()) return 0
        val orphaned = effectiveRepository.findAllBySourceUids(sourceUids)
        val deleted = effectiveRepository.deleteAllBySourceUids(sourceUids)
        deleteMergedObjects(orphaned)
        if (deleted > 0) {
            logger.debug { "Deleted $deleted effective configuration row(s) referencing ${sourceUids.size} source uid(s)" }
        }
        return deleted
    }

    open suspend fun effectiveDelete(appName: String, configName: String, maxVersion: String):
            DeleteResponseDto = supervisorScope {
        val version = ConfigVersion.parse(maxVersion)
        val scopes = listOf(
            ConfigurationScope.user(userSecurityContext.getCurrentUserUid()),
            ConfigurationScope.account(userSecurityContext.getAccountUid()),
            ConfigurationScope.Default,
        )

        val entitiesPerScope = scopes.map { scope -> findEntitiesToDelete(appName, configName, scope, version) }

        val allEntities = entitiesPerScope.flatten()
        if (allEntities.isEmpty()) {
            throw ConfigurationNotFoundException(
                "Configurations not found: $appName, $configName, $maxVersion"
            )
        }

        deleteBySourceUids(allEntities.map { it.uid })

        val results = scopes.zip(entitiesPerScope)
            .map { (scope, entities) -> async { deleteFromDBAndS3(appName, configName, scope, entities) } }
            .awaitAll()
            .filterNotNull()

        val overallCount = results.sumOf { it.s3KeyList.size }
        val failedCount = results.sumOf { it.failedKeysCount }
        val deletedCount = overallCount - failedCount

        logger.debug {
            "Delete operation completed: $appName, config: $configName, version: $version. " +
                    "Overall: $overallCount, Deleted: $deletedCount, Failed: $failedCount"
        }
        DeleteResponseDto(
            overallCount = overallCount, deletedCount = deletedCount, failedCount = failedCount
        )
    }

    private suspend fun findEntitiesToDelete(
        appName: String,
        configName: String,
        scope: ConfigurationScope,
        version: ConfigVersion,
    ): List<Configuration> = repository.findUpToVersionByProps(
        appName = appName,
        configName = configName,
        type = scope.type,
        accountUid = scope.accountUid,
        userUid = scope.userUid,
        maxVersion = version.toIntArray(),
    )

    private suspend fun deleteFromDBAndS3(
        appName: String,
        configName: String,
        scope: ConfigurationScope,
        entities: List<Configuration>,
    ): DeleteStatusDto? = coroutineScope {
        try {
            if (entities.isEmpty()) {
                logger.warn { "No configurations found in DB for $appName/$configName/${scope.type}" }
                return@coroutineScope null
            }
            val s3KeyList = entities.map { it.s3key }
            repository.deleteAll(entities)

            val s3FailureCount = s3KeyList.map { key ->
                async {
                    try {
                        storageService.delete(key)
                        false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.error(e) { "Failed to delete from S3: $key for $appName/$configName/$scope" }
                        true
                    }
                }
            }.awaitAll().count { it }

            if (s3FailureCount > 0) {
                logger.error {
                    "Partially deleted for $appName/$configName/${scope.type}: " +
                        "DB deleted, but $s3FailureCount/${s3KeyList.size} S3 objects failed"
                }
            }
            DeleteStatusDto(s3KeyList, s3FailureCount)
        } catch (e: RuntimeException) {
            logger.error(e) {
                "Error deleting configuration for $appName/$configName/$scope"
            }
            DeleteStatusDto()
        }
    }

    private suspend fun saveEffectiveConfiguration(
        resolved: ResolvedEffectiveConfiguration,
        requestedMaxVersion: ConfigVersion,
    ) {
        val sourcesByType = resolved.sources.associateBy { it.type }
        val winningSource = resolved.sources.last()
        effectiveRepository.upsertByKey(
            strategy = resolved.strategy,
            strategyVersion = resolved.strategyVersion,
            appName = resolved.appName,
            configName = resolved.configName,
            objectKey = resolved.objectKey,
            mimeType = resolved.mimeType,
            contentSha256 = resolved.checksum,
            resolvedVersion = winningSource.version,
            requestedMaxVersion = requestedMaxVersion.toIntArray(),
            defaultSourceUid = sourcesByType[ConfigurationType.DEFAULT]?.uid,
            accountSourceUid = sourcesByType[ConfigurationType.ACCOUNT]?.uid,
            userSourceUid = sourcesByType[ConfigurationType.USER]?.uid,
        )
    }

    private suspend fun resolveSources(
        appName: String,
        configName: String,
        version: ConfigVersion,
        targetUserUid: UUID,
        targetAccountUid: UUID,
    ): List<Configuration> = withIoAndMdc {
        listOf(
            ConfigurationScope.Default,
            ConfigurationScope.account(targetAccountUid),
            ConfigurationScope.user(targetUserUid),
        )
            .map { scope -> async { findEffectiveForScope(appName, configName, version, scope) } }
            .awaitAll()
            .filterNotNull()
    }

    private suspend fun findEffectiveForScope(
        appName: String,
        configName: String,
        version: ConfigVersion,
        scope: ConfigurationScope,
    ): Configuration? {
        return repository.findBestVersion(
            appName = appName,
            configName = configName,
            type = scope.type,
            maxVersion = version.toIntArray(),
            accountUid = scope.accountUid,
            userUid = scope.userUid,
        ) ?: run {
            logger.debug { "No configuration found in DB for ${scope.type}: $appName/$configName/$version" }
            null
        }
    }
}
