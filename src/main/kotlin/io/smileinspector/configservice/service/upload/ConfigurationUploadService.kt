package io.smileinspector.configservice.service.upload

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Value
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.dto.ConfigurationResponseDto
import io.smileinspector.configservice.dto.CopyConfigurationRequestDto
import io.smileinspector.configservice.dto.InitiateUpdateUploadRequestDto
import io.smileinspector.configservice.dto.InitiateUploadRequestDto
import io.smileinspector.configservice.dto.InitiateUploadResponseDto
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.exception.ConfigurationAlreadyExistsException
import io.smileinspector.configservice.exception.InvalidConfigurationContentException
import io.smileinspector.configservice.exception.InvalidConfigurationSetMemberException
import io.smileinspector.configservice.exception.UploadNotCompletedException
import io.smileinspector.configservice.model.ConfigVersion
import io.smileinspector.configservice.model.ConfigurationScope
import io.smileinspector.configservice.model.toScope
import io.smileinspector.configservice.service.AccessAction
import io.smileinspector.configservice.service.AccessControlService
import io.smileinspector.configservice.service.ConfigurationService
import io.smileinspector.configservice.service.ConfigurationSetService
import io.smileinspector.configservice.service.toScope
import io.smileinspector.configservice.service.StorageService
import io.smileinspector.configservice.service.validation.ConfigurationContentValidator
import io.smileinspector.configservice.util.buildS3Key
import io.smileinspector.configservice.util.toHexString
import io.smileinspector.configservice.util.withIoAndMdc
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import software.amazon.awssdk.services.s3.model.NoSuchKeyException
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

private val logger = KotlinLogging.logger {}

@Singleton
open class ConfigurationUploadService(
    private val storageService: StorageService,
    private val uploadTokenService: UploadTokenService,
    private val configurationService: ConfigurationService,
    private val userSecurityContext: UserSecurityContext,
    private val accessControlService: AccessControlService,
    private val configurationSetService: ConfigurationSetService,
    private val contentValidators: List<ConfigurationContentValidator>,
    @Value("\${app.upload.expiration-minutes}") private val expirationMinutes: Int,
) {

    suspend fun initiate(dto: InitiateUploadRequestDto): InitiateUploadResponseDto {
        val set = dto.configurationSetUid?.let { configurationSetService.findEntityByUid(it) }
        val appName = dto.appName.trim()
        if (set != null && appName !in set.appNames) {
            throw InvalidConfigurationSetMemberException(
                "Configuration set ${set.uid} does not target app '$appName'"
            )
        }
        // A member's scope and version come from its set, never from the request, so a set cannot
        // end up holding rows that disagree with it.
        val scope = set?.toScope() ?: ConfigurationScope.from(dto.type, dto.accountUid, dto.userUid)
        val version = set?.configVersion ?: ConfigVersion.parse(dto.version)
        val accountUid = accessControlService.requireAccessAndResolveAccount(scope, AccessAction.CREATE)
        val s3key = buildS3Key(
            version = version.toString(),
            scope = scope,
            appName = appName,
            configName = dto.configName,
        )

        val maybeExistingConfiguration = Configuration.build(
            appName = appName,
            configName = dto.configName,
            version = version,
            mimeType = dto.mimeType,
            type = scope.type,
            s3key = s3key,
            contentSha256 = "",
            createdByUid = userSecurityContext.getCurrentUserUid(),
            accountUid = accountUid,
            userUid = scope.userUid,
            configurationSetUid = set?.uid,
        )
        if (configurationService.existsInDb(maybeExistingConfiguration)) {
            throw ConfigurationAlreadyExistsException(
                "Configuration already exists: $appName, ${dto.configName}, $version"
            )
        }

        val expiresAt = Instant.now().plusSeconds(expirationMinutes * 60L)
        val token = UploadToken(
            s3key = s3key,
            appName = appName,
            configName = dto.configName,
            version = version.toString(),
            mimeType = dto.mimeType,
            type = scope.type.name,
            accountUid = accountUid?.toString(),
            userUid = scope.userUid?.toString(),
            expiresAtEpochMilli = expiresAt.toEpochMilli(),
            configurationSetUid = set?.uid?.toString(),
        )

        val uploadToken = uploadTokenService.sign(token)
        val presignedUrl = storageService.generatePresignedPutUrl(s3key, dto.mimeType, expirationMinutes)

        logger.info { "Initiated upload for ${dto.appName}/${dto.configName}/$version, s3key=$s3key" }
        return InitiateUploadResponseDto(
            uploadToken = uploadToken,
            presignedUrl = presignedUrl,
            expiresAt = expiresAt,
        )
    }

    open suspend fun complete(uploadToken: String): ConfigurationResponseDto {
        val token = uploadTokenService.verify(uploadToken)
        val type = ConfigurationType.valueOf(token.type)
        val accountUid = token.accountUid?.let { UUID.fromString(it) }
        val userUid = token.userUid?.let { UUID.fromString(it) }
        val version = ConfigVersion.parse(token.version)

        val configEntity = Configuration.build(
            appName = token.appName,
            configName = token.configName,
            version = version,
            mimeType = token.mimeType,
            type = type,
            s3key = token.s3key,
            contentSha256 = "",
            createdByUid = userSecurityContext.getCurrentUserUid(),
            accountUid = accountUid,
            userUid = userUid,
            configurationSetUid = token.configurationSetUid?.let { UUID.fromString(it) },
        )

        // Early read-only check to skip S3 read on obvious duplicates.
        // The real guard is inside configurationService.saveConfiguration() where check + save are atomic.
        if (configurationService.existsInDb(configEntity)) {
            throw ConfigurationAlreadyExistsException(
                "Configuration already exists: ${token.appName}, ${token.configName}, ${token.version}"
            )
        }

        val (contentSha256, validationError) = digestAndValidateStoredObject(token.s3key, token.mimeType)
        if (validationError != null) {
            logger.warn { "Post-upload validation failed for ${token.s3key}: ${validationError.message}" }
            storageService.deleteQuietly(token.s3key, "create validation failed")
            throw validationError
        }

        configEntity.contentSha256 = contentSha256
        val result = configurationService.saveConfiguration(configEntity)
        logger.info { "Completed upload: ${token.appName}/${token.configName}/${token.version}" }
        return result
    }

    open suspend fun copy(sourceConfigurationUid: UUID, dto: CopyConfigurationRequestDto): ConfigurationResponseDto {
        val source = configurationService.findByUid(sourceConfigurationUid)
        val sourceAccountUid = accessControlService
            .requireAccessAndResolveAccount(source.toScope(), AccessAction.READ, sourceConfigurationUid)

        val set = dto.configurationSetUid?.let { configurationSetService.findEntityByUid(it) }
        val appName = dto.appName?.trim() ?: source.appName
        if (set != null && appName !in set.appNames) {
            throw InvalidConfigurationSetMemberException(
                "Configuration set ${set.uid} does not target app '$appName'"
            )
        }
        val scope = when {
            set != null -> set.toScope()
            // A USER row keeps the account its owner belongs to, so a copy to ACCOUNT lands there by default
            dto.type != null -> ConfigurationScope.from(
                dto.type,
                dto.accountUid ?: sourceAccountUid,
                dto.userUid ?: source.userUid,
            )

            else -> {
                require(dto.accountUid == null && dto.userUid == null) {
                    "type is required to copy into another account or user"
                }
                source.toScope()
            }
        }
        val version = set?.configVersion ?: dto.version?.let { ConfigVersion.parse(it) } ?: source.configVersion
        val accountUid = accessControlService.requireAccessAndResolveAccount(scope, AccessAction.CREATE)
        val targetS3Key = buildS3Key(
            version = version.toString(),
            scope = scope,
            appName = appName,
            configName = source.configName,
        )

        val copy = Configuration.build(
            appName = appName,
            configName = source.configName,
            version = version,
            mimeType = source.mimeType,
            type = scope.type,
            s3key = targetS3Key,
            contentSha256 = source.contentSha256,
            createdByUid = userSecurityContext.getCurrentUserUid(),
            accountUid = accountUid,
            userUid = scope.userUid,
            configurationSetUid = set?.uid,
        )
        // Saved first: the row is what reserves the target key, so a concurrent copy cannot overwrite its object
        val result = configurationService.saveConfiguration(copy)
        try {
            storageService.copy(source.s3key, targetS3Key)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            configurationService.deleteConfiguration(copy)
            throw e
        }
        logger.info { "Copied configuration uid=$sourceConfigurationUid to $appName/${source.configName}/$version" }
        return result
    }

    suspend fun initiateUpdate(configUid: UUID, dto: InitiateUpdateUploadRequestDto): InitiateUploadResponseDto {
        val existing = configurationService.findByUid(configUid)
        accessControlService.requireAccessAndResolveAccount(existing.toScope(), AccessAction.UPDATE, configUid)
        val uploadS3Key = "${canonicalKeyOf(existing)}__upload_${UUID.randomUUID()}"

        val expiresAt = Instant.now().plusSeconds(expirationMinutes * 60L)
        val token = UploadToken(
            s3key = uploadS3Key,
            appName = existing.appName,
            configName = existing.configName,
            version = existing.versionString,
            mimeType = dto.mimeType,
            type = existing.type.name,
            accountUid = existing.accountUid?.toString(),
            userUid = existing.userUid?.toString(),
            expiresAtEpochMilli = expiresAt.toEpochMilli(),
            existingConfigUid = configUid.toString(),
        )

        val uploadToken = uploadTokenService.sign(token)
        val presignedUrl = storageService.generatePresignedPutUrl(uploadS3Key, dto.mimeType, expirationMinutes)

        logger.info { "Initiated update upload for uid=$configUid, s3key=$uploadS3Key" }
        return InitiateUploadResponseDto(
            uploadToken = uploadToken,
            presignedUrl = presignedUrl,
            expiresAt = expiresAt,
        )
    }

    private fun canonicalKeyOf(existing: Configuration): String = buildS3Key(
        version = existing.versionString,
        scope = existing.toScope(),
        appName = existing.appName,
        configName = existing.configName,
    )

    open suspend fun completeUpdate(uploadToken: String): ConfigurationResponseDto {
        val token = uploadTokenService.verify(uploadToken)
        val existingConfigUid = token.existingConfigUid
            ?: throw IllegalArgumentException("Upload token is not for an update operation")

        val existing = configurationService.findByUid(UUID.fromString(existingConfigUid))

        val (contentSha256, validationError) = digestAndValidateStoredObject(token.s3key, token.mimeType)
        if (validationError != null) {
            logger.warn { "Post-upload validation failed for ${token.s3key}: ${validationError.message}" }
            storageService.deleteQuietly(token.s3key, "update validation failed")
            throw validationError
        }

        val canonicalS3Key = canonicalKeyOf(existing)
        storageService.copy(token.s3key, canonicalS3Key)

        val oldS3Key = existing.s3key
        val updated = configurationService.updateConfiguration(
            existing = existing,
            newS3Key = canonicalS3Key,
            newContentSha256 = contentSha256,
            newMimeType = token.mimeType,
            modifiedByUid = userSecurityContext.getCurrentUserUid(),
        )

        storageService.deleteQuietly(token.s3key, "staged upload")
        if (oldS3Key != canonicalS3Key) {
            storageService.deleteQuietly(oldS3Key, "superseded key")
        }

        val downloadUrl = storageService.generatePresignedUrl(updated.s3key)
        logger.info { "Completed update: uid=$existingConfigUid" }
        return ConfigurationResponseDto.from(updated, downloadUrl)
    }

    private suspend fun digestAndValidateStoredObject(
        s3key: String,
        mimeType: String,
    ): Pair<String, InvalidConfigurationContentException?> {
        val inputStream = try {
            storageService.getObjectInputStream(s3key)
        } catch (e: NoSuchKeyException) {
            throw UploadNotCompletedException("Upload not completed: object not found in storage for key $s3key")
        }
        return withIoAndMdc {
            inputStream.use { stream ->
                val digest = MessageDigest.getInstance("SHA-256")
                val digestStream = DigestInputStream(stream, digest)
                val validator = contentValidators.firstOrNull { it.supports(mimeType) }
                val error: InvalidConfigurationContentException? = if (validator != null) {
                    runCatching { validator.validateStream(mimeType, digestStream) }
                        .exceptionOrNull() as? InvalidConfigurationContentException
                } else {
                    digestStream.copyTo(OutputStream.nullOutputStream())
                    null
                }
                Pair(digest.digest().toHexString(), error)
            }
        }
    }
}
