package io.smileinspector.configservice.controller.external

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.data.model.Pageable
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Consumes
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Delete
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Patch
import io.micronaut.http.annotation.PathVariable
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.QueryValue
import io.micronaut.http.annotation.Status
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.micronaut.security.rules.SecurityRule
import io.smileinspector.configservice.auth.annotation.PermissionsAllowed
import io.smileinspector.configservice.controller.internal.withDefaultModifiedAtDesc
import io.smileinspector.configservice.dto.ConfigurationSetListResponseDto
import io.smileinspector.configservice.dto.ConfigurationSetResponseDto
import io.smileinspector.configservice.dto.CreateConfigurationSetRequestDto
import io.smileinspector.configservice.dto.UpdateConfigurationSetRequestDto
import io.smileinspector.configservice.entity.ConfigurationSet
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.service.ConfigurationSetService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import java.util.UUID

private val logger = KotlinLogging.logger {}

@Controller("/v1/configuration-sets")
@Tag(name = "Configuration Sets")
@OpenAPIGroup("public", "private")
open class ConfigurationSetsController(
    private val service: ConfigurationSetService,
) {

    @Post
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "Create a configuration set",
        description = "Members are added afterwards through the configuration upload endpoints, " +
            "passing configurationSetUid. They inherit the set's version, type and target uid."
    )
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.CREATED)
    open suspend fun createConfigurationSet(@Body @Valid request: CreateConfigurationSetRequestDto): ConfigurationSetResponseDto {
        logger.info { "Creating configuration set ${request.name} type=${request.type} apps=${request.appNames}" }
        return service.create(request)
    }

    @Get
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "List configuration sets with role-based filtering",
        description = "Members are not included; fetch a single set to get them."
    )
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun listConfigurationSets(
        @QueryValue type: ConfigurationType?,
        @QueryValue accountUid: UUID?,
        @QueryValue userUid: UUID?,
        @QueryValue versionMin: String?,
        @QueryValue versionMax: String?,
        @QueryValue searchTerm: String?,
        pageable: Pageable,
    ): ConfigurationSetListResponseDto {
        logger.info {
            "Listing configuration sets: type=$type accountUid=$accountUid userUid=$userUid " +
                "versionMin=$versionMin versionMax=$versionMax"
        }
        return service.list(
            type, accountUid, userUid, versionMin, versionMax, searchTerm,
            withDefaultModifiedAtDesc(pageable, ConfigurationSet::class),
        )
    }

    @Patch("/{uid}")
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "Rename a configuration set or change which apps it targets",
        description = "Type, scope and version are fixed at creation - they are baked into every " +
            "member's storage key. Dropping an app deletes that app's member configurations."
    )
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun updateConfigurationSet(
        @PathVariable uid: UUID,
        @Body @Valid request: UpdateConfigurationSetRequestDto,
    ): ConfigurationSetResponseDto {
        logger.info { "Updating configuration set uid=$uid" }
        return service.update(uid, request)
    }

    @Delete("/{uid}")
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(summary = "Delete a configuration set and every configuration in it")
    @Consumes(MediaType.ALL)
    @Status(HttpStatus.NO_CONTENT)
    open suspend fun deleteConfigurationSetByUid(@PathVariable uid: UUID) {
        logger.info { "Deleting configuration set uid=$uid" }
        service.deleteByUid(uid)
    }

    @Delete("/{uid}/configurations")
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "Remove a configuration from a set, for every app the set targets",
        description = "Members cannot be deleted through /v1/configurations/{uid}; the set owns them."
    )
    @Consumes(MediaType.ALL)
    @Status(HttpStatus.NO_CONTENT)
    open suspend fun deleteConfigurationSetMembers(
        @PathVariable uid: UUID,
        @QueryValue configName: String,
    ) {
        logger.info { "Deleting members of set uid=$uid configName=$configName" }
        service.deleteMembersByConfigName(uid, configName)
    }

    @Get("/{uid}")
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "Get a configuration set with all its member configurations",
        description = "Members carry presigned download URLs, same as GET /v1/configurations/{uid}."
    )
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun getConfigurationSetByUid(@PathVariable uid: UUID): ConfigurationSetResponseDto {
        logger.info { "Getting configuration set by uid=$uid" }
        return service.getByUid(uid)
    }
}
