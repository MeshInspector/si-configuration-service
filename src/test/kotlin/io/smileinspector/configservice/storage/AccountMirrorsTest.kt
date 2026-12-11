package io.smileinspector.configservice.storage

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.client.AccountRegionsApiClient
import io.smileinspector.configservice.client.dto.AccountRegionsResponseDto
import java.net.URI
import java.util.UUID

class AccountMirrorsTest : StringSpec({

    val presigned = URI(
        "https://configservice-files.s3.amazonaws.com/accounts/a%20b.json?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Signature=abc%2Fdef"
    ).toURL()
    val mirrored =
        "https://configservice-files-s3.mirror.example/accounts/a%20b.json?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Signature=abc%2Fdef"

    fun securityContext(accountUid: UUID?) = mockk<UserSecurityContext> { every { findAccountUid() } returns accountUid }

    "routes a link of a mirrored region through the bucket's mirror host and asks AMS once per account" {
        val client = mockk<AccountRegionsApiClient>()
        coEvery { client.getCurrentAccountRegions() } returns AccountRegionsResponseDto(mapOf("us-east-1" to "mirror.example"))
        val mirrors = AccountMirrors(client, securityContext(UUID.randomUUID()))

        mirrors.mirroredUrl(presigned, "configservice-files", "us-east-1") shouldBe mirrored
        mirrors.mirroredUrl(presigned, "configservice-files", "us-east-1") shouldBe mirrored
        coVerify(exactly = 1) { client.getCurrentAccountRegions() }
    }

    "leaves a link unchanged for a region without a mirror" {
        val client = mockk<AccountRegionsApiClient>()
        coEvery { client.getCurrentAccountRegions() } returns AccountRegionsResponseDto(mapOf("eu-central-1" to "mirror.example"))

        AccountMirrors(client, securityContext(UUID.randomUUID()))
            .mirroredUrl(presigned, "configservice-files", "us-east-1") shouldBe presigned.toExternalForm()
    }

    "leaves a link unchanged without an account and when AMS fails" {
        val failing = mockk<AccountRegionsApiClient>()
        coEvery { failing.getCurrentAccountRegions() } throws RuntimeException("ams is unavailable")

        AccountMirrors(mockk(), securityContext(null))
            .mirroredUrl(presigned, "configservice-files", "us-east-1") shouldBe presigned.toExternalForm()
        AccountMirrors(failing, securityContext(UUID.randomUUID()))
            .mirroredUrl(presigned, "configservice-files", "us-east-1") shouldBe presigned.toExternalForm()
    }
})
