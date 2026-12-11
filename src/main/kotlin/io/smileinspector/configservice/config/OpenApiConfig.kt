package io.smileinspector.configservice.config

import io.micronaut.openapi.annotation.OpenAPIGroupInfo
import io.swagger.v3.oas.annotations.OpenAPIDefinition
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType
import io.swagger.v3.oas.annotations.info.Info
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.security.SecurityScheme
import io.swagger.v3.oas.annotations.tags.Tag


private const val API_DESCRIPTION =
    "The Configuration Service API provides access to user-level, account-level, and resolved application configurations in SmileInspector. It allows integrations to retrieve available configuration records and obtain the effective configuration after scope-based priority rules are applied."

@OpenAPIDefinition(
    info = Info(
        title = "Configuration Service API",
        version = "1.0.0",
        description = API_DESCRIPTION
    ),
    security = [SecurityRequirement(name = "BearerAuth")]
)
@SecurityScheme(
    name = "BearerAuth",
    type = SecuritySchemeType.HTTP,
    scheme = "bearer",
    bearerFormat = "JWT",
    `in` = SecuritySchemeIn.HEADER
)
@OpenAPIGroupInfo(
    names = ["public"],
    info = OpenAPIDefinition(
        info = Info(
            title = "Configuration Service API",
            version = "1.0.0",
            description = API_DESCRIPTION
        ),
        security = [SecurityRequirement(name = "BearerAuth")],
        tags = [
            Tag(name = "Effective Configurations", description = "Resolved configuration with scope priority merging (USER > ACCOUNT > DEFAULT)")
        ]
    )
)
@OpenAPIGroupInfo(
    names = ["private"],
    info = OpenAPIDefinition(
        info = Info(
            title = "Configuration Service API (Private)",
            version = "1.0.0",
            description = API_DESCRIPTION
        ),
        security = [SecurityRequirement(name = "BearerAuth")],
        tags = [
            Tag(name = "Effective Configurations", description = "Resolved configuration with scope priority merging (USER > ACCOUNT > DEFAULT)"),
            Tag(name = "Health Check", description = "Service health status"),
            Tag(name = "Default Configurations", description = "CRUD operations for default (global) configurations"),
            Tag(name = "User Configurations", description = "CRUD operations for user-scoped configurations"),
            Tag(name = "Account Configurations", description = "CRUD operations for account-scoped configurations"),
            Tag(name = "Configuration Queries", description = "Search and list configurations by name across all scopes"),
            Tag(name = "Secrets", description = "API keys SmileInspector needs, filtered by user permissions")
        ]
    )
)
class OpenApiDefinition
