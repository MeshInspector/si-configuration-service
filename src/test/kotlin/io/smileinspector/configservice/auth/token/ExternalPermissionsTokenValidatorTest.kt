package io.smileinspector.configservice.auth.token

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.micronaut.http.HttpRequest
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.smileinspector.configservice.auth.context.USER_EMAIL_ATTR
import io.smileinspector.configservice.client.UsersApiClient
import io.smileinspector.configservice.client.dto.PermissionsResponseDto
import io.smileinspector.configservice.controller.internal.HEALTH_CHECK_PATH
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import java.util.UUID

class ExternalPermissionsTokenValidatorTest : StringSpec({

    val usersApiClient = mockk<UsersApiClient>()
    val validator = ExternalPermissionsTokenValidator(usersApiClient)

    beforeTest {
        coEvery { usersApiClient.fetchPermissions(any()) } throws RuntimeException("users-api is down")
    }

    "does not resolve permissions for the health check" {
        val authentications = validator.validateToken("pt-probe", HttpRequest.GET<Any>(HEALTH_CHECK_PATH)).asFlow().toList()

        authentications.shouldBeEmpty()
        coVerify(exactly = 0) { usersApiClient.fetchPermissions(any()) }
    }

    "resolves permissions for any other path" {
        validator.validateToken("pt-probe", HttpRequest.GET<Any>("$HEALTH_CHECK_PATH/other")).asFlow().toList()

        coVerify(exactly = 1) { usersApiClient.fetchPermissions("Bearer pt-probe") }
    }

    "keeps the email of the user" {
        coEvery { usersApiClient.fetchPermissions("Bearer token") } returns PermissionsResponseDto(
            userUid = UUID.randomUUID(),
            userEmail = "user@example.com",
            disabled = false,
            username = "user",
            accountUid = UUID.randomUUID(),
            accountName = "Account",
            permissions = emptyList(),
        )

        val authentication = validator.validateToken("token", HttpRequest.GET<Any>("/v1/installers")).asFlow().toList().single()

        authentication.attributes[USER_EMAIL_ATTR] shouldBe "user@example.com"
    }
})
