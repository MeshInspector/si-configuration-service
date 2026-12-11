package io.smileinspector.configservice.controller.external

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Consumes
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Delete
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.PathVariable
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.QueryValue
import io.micronaut.http.annotation.Status
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.smileinspector.configservice.auth.annotation.PermissionsAllowed
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.auth.permission.Permission
import io.smileinspector.configservice.dto.EffectiveConfigurationResponse
import io.smileinspector.configservice.service.effective.EffectiveConfigurationService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.constraints.NotBlank
import java.util.UUID

private val logger = KotlinLogging.logger {}

@Controller("/v1/configurations/effective")
@Tag(name = "Effective Configurations")
@OpenAPIGroup("public", "private")
open class EffectiveConfigurationController(
    private val service: EffectiveConfigurationService,
    private val userSecurityContext: UserSecurityContext,
) {

    @Get("/{appName}/{configName}")
    @Operation(
        summary = "Get effective configuration up to max version",
        description = "Get effective configuration up to max version. " +
                "Pass userUid to view another user's effective configuration — allowed for root_admin " +
                "(any user) and account_admin (users in the caller's account)."
    )
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun get(
        @PathVariable @NotBlank appName: String,
        @PathVariable @NotBlank configName: String,
        @QueryValue @NotBlank maxVersion: String,
        @QueryValue userUid: UUID?,
    ): EffectiveConfigurationResponse {
        if (userUid != null && userUid != userSecurityContext.getCurrentUserUid()) {
            logger.info {
                "Cross-user effective lookup: caller=${userSecurityContext.getCurrentUserUid()} " +
                        "target=$userUid $appName/$configName maxVersion=$maxVersion"
            }
        } else {
            logger.info { "Getting effective configurations: $appName, $configName, $maxVersion" }
        }

        return service.getEffective(appName, configName, maxVersion, userUid)
    }

    @Get("/by-uid/{uid}")
    @PermissionsAllowed(Permission.ROOT_ADMIN, Permission.ACCOUNT_ADMIN)
    @Operation(
        summary = "Get effective configuration by uid",
        description = "Returns the indexed effective-configuration row identified by its uid. " +
                "ROOT_ADMIN sees any row; ACCOUNT_ADMIN only sees rows in their own account."
    )
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun getByUid(@PathVariable uid: UUID): EffectiveConfigurationResponse {
        logger.info { "Getting effective configuration by uid: $uid" }
        return service.getByUid(uid)
    }

    @Delete("/by-uid/{uid}")
    @PermissionsAllowed(Permission.ROOT_ADMIN, Permission.ACCOUNT_ADMIN)
    @Operation(
        summary = "Delete effective configuration by uid",
        description = "Removes the indexed effective-configuration row. For `json-merge` rows the " +
                "merged S3 cache object is also deleted; `direct-override` rows reuse the source's " +
                "s3key and never touch it. ACCOUNT_ADMIN is scoped to their own account."
    )
    @Consumes(MediaType.ALL)
    @Status(HttpStatus.NO_CONTENT)
    open suspend fun deleteByUid(@PathVariable uid: UUID) {
        logger.info { "Deleting effective configuration by uid: $uid" }
        service.deleteByUid(uid)
    }
}
