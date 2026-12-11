package io.smileinspector.configservice.controller.external

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.data.model.Pageable
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Consumes
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Delete
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.PathVariable
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.QueryValue
import io.micronaut.http.annotation.Status
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.micronaut.security.rules.SecurityRule
import io.smileinspector.configservice.auth.annotation.PermissionsAllowed
import io.smileinspector.configservice.controller.internal.withDefaultModifiedAtDesc
import io.smileinspector.configservice.dto.CompleteUploadRequestDto
import io.smileinspector.configservice.dto.ConfigurationListResponseDto
import io.smileinspector.configservice.dto.ConfigurationResponseDto
import io.smileinspector.configservice.dto.CopyConfigurationRequestDto
import io.smileinspector.configservice.dto.CreateConfigurationRequestDto
import io.smileinspector.configservice.dto.InitiateUpdateUploadRequestDto
import io.smileinspector.configservice.dto.InitiateUploadRequestDto
import io.smileinspector.configservice.dto.InitiateUploadResponseDto
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.service.ConfigurationService
import io.smileinspector.configservice.service.upload.ConfigurationUploadService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import java.util.UUID

private val logger = KotlinLogging.logger {}

@Controller("/v1/configurations")
@Tag(name = "Configurations")
@OpenAPIGroup("public", "private")
open class ConfigurationsController(
    private val configurationService: ConfigurationService,
    private val uploadService: ConfigurationUploadService,
) {

    @Get
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "List configurations with role-based filtering",
        description = "Lists configurations visible to the current user. Root admins see all configs, " +
            "account admins see their account's configs, regular users see only their own."
    )
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun list(
        @QueryValue type: ConfigurationType?,
        @QueryValue accountUid: UUID?,
        @QueryValue userUid: UUID?,
        @QueryValue versionMin: String?,
        @QueryValue versionMax: String?,
        @QueryValue searchTerm: String?,
        pageable: Pageable,
    ): ConfigurationListResponseDto {
        logger.info {
            "Listing configurations: type=$type, accountUid=$accountUid, userUid=$userUid, " +
                "versionMin=$versionMin, versionMax=$versionMax, searchTerm=$searchTerm"
        }
        return configurationService.listAll(
            type, accountUid, userUid, versionMin, versionMax, searchTerm,
            withDefaultModifiedAtDesc(pageable, Configuration::class),
        )
    }

    @Post("/uploads/presigned-urls")
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "Initiate a presigned upload for creating a new configuration",
        description = "Returns an uploadToken and a presigned S3 PUT URL. Upload the file directly to the presigned URL, then call /uploads/complete to finalize."
    )
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun create(@Body @Valid request: CreateConfigurationRequestDto): InitiateUploadResponseDto {
        logger.info { "Initiating create upload for ${request.appName}/${request.configName}/${request.version} type=${request.type}" }
        val initiateDto = InitiateUploadRequestDto(
            appName = request.appName,
            configName = request.configName,
            version = request.version,
            mimeType = request.mimeType,
            type = request.type,
            accountUid = request.accountUid,
            userUid = request.userUid,
            configurationSetUid = request.configurationSetUid,
        )
        return uploadService.initiate(initiateDto)
    }

    @Post("/uploads/complete")
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "Complete a presigned upload for creating a new configuration",
        description = "Validates the uploaded file and saves the configuration. Call this after uploading the file to the presigned URL returned by /uploads/presigned-urls."
    )
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.CREATED)
    open suspend fun completeCreate(@Body @Valid request: CompleteUploadRequestDto): ConfigurationResponseDto {
        logger.info { "Completing create upload" }
        return uploadService.complete(request.uploadToken)
    }

    @Get("/{uid}")
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(summary = "Get configuration by UID")
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun getByUid(@PathVariable uid: UUID): ConfigurationResponseDto {
        logger.info { "Getting configuration by uid=$uid" }
        return configurationService.getByUid(uid)
    }

    @Delete("/{uid}")
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(summary = "Delete configuration by UID")
    @Consumes(MediaType.ALL)
    @Status(HttpStatus.NO_CONTENT)
    open suspend fun deleteByUid(@PathVariable uid: UUID) {
        logger.info { "Deleting configuration by uid=$uid" }
        configurationService.deleteByUid(uid)
    }

    @Post("/{uid}/copy")
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "Copy a configuration into another version",
        description = "Copies the stored file and its metadata under a new version, app name or configuration set. " +
            "A target configuration set imposes its own scope and version, as it does on upload."
    )
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.CREATED)
    open suspend fun copy(
        @PathVariable uid: UUID,
        @Body @Valid request: CopyConfigurationRequestDto,
    ): ConfigurationResponseDto {
        logger.info { "Copying configuration uid=$uid to version=${request.version} appName=${request.appName}" }
        return uploadService.copy(uid, request)
    }

    @Post("/{uid}/uploads/presigned-urls")
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "Initiate a presigned upload for updating an existing configuration",
        description = "Returns an uploadToken and a presigned S3 PUT URL. Upload the file directly to the presigned URL, then call complete."
    )
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun initiateUpdate(
        @PathVariable uid: UUID,
        @Body request: InitiateUpdateUploadRequestDto,
    ): InitiateUploadResponseDto {
        logger.info { "Initiating update upload for uid=$uid" }
        return uploadService.initiateUpdate(uid, request)
    }

    @Post("/{uid}/uploads/complete")
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "Complete a presigned upload for updating an existing configuration",
        description = "Validates the uploaded file and updates the configuration. Call this after uploading the file to the presigned URL."
    )
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun completeUpdate(
        @PathVariable uid: UUID,
        @Body @Valid request: CompleteUploadRequestDto,
    ): ConfigurationResponseDto {
        logger.info { "Completing update upload for uid=$uid" }
        return uploadService.completeUpdate(request.uploadToken)
    }
}
