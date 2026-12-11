package io.smileinspector.configservice.controller.internal

import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.Status
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.micronaut.security.rules.SecurityRule
import io.smileinspector.configservice.auth.annotation.PermissionsAllowed
import io.smileinspector.configservice.service.SecretsService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag

@Controller("/v1/configurations/smileinspector-keys")
@Tag(name = "Secrets")
@OpenAPIGroup("private")
open class SecretsController(
    private val service: SecretsService,
) {

    @Get
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "Get the API keys SmileInspector needs",
        description = "Returns a map of key name to key value. `jira_api_user` and `jira_api_key` are always there. " +
            "`dentalmesh_api_key` is there only for users with the `allow_ai_cbct_segmentation` or `root_admin` permission. " +
            "A key that cannot be read from SSM is left out; the two Jira keys come only together."
    )
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun list(): Map<String, String> = service.list()
}
