package io.smileinspector.configservice.service

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.smileinspector.configservice.auth.context.UserSecurityContext
import software.amazon.awssdk.services.ssm.SsmAsyncClient
import software.amazon.awssdk.services.ssm.model.GetParameterRequest
import software.amazon.awssdk.services.ssm.model.GetParameterResponse
import software.amazon.awssdk.services.ssm.model.Parameter
import software.amazon.awssdk.services.ssm.model.ParameterNotFoundException
import java.time.Duration
import java.util.concurrent.CompletableFuture

private const val JIRA_USER_PARAMETER = "/test/JIRA_USER"
private const val JIRA_PARAMETER = "/test/JIRA_TOKEN"
private const val DENTALMESH_PARAMETER = "/test/DENTALMESH_TOKEN"

class SecretsServiceTest : StringSpec({

    fun service(parameters: Map<String, String>, cbctSegmentation: Boolean, root: Boolean = false): SecretsService {
        val ssm = mockk<SsmAsyncClient> {
            every { getParameter(any<GetParameterRequest>()) } answers {
                val name = firstArg<GetParameterRequest>().name()
                val value = parameters[name]
                    ?: return@answers CompletableFuture.failedFuture(ParameterNotFoundException.builder().build())
                CompletableFuture.completedFuture(
                    GetParameterResponse.builder().parameter(Parameter.builder().value(value).build()).build()
                )
            }
        }
        val context = mockk<UserSecurityContext> {
            every { hasCbctSegmentationPermission() } returns cbctSegmentation
            every { hasRootPermission() } returns root
        }
        return SecretsService(ssm, context, JIRA_USER_PARAMETER, JIRA_PARAMETER, DENTALMESH_PARAMETER, Duration.ofMinutes(5))
    }

    val bothKeys = mapOf(
        JIRA_USER_PARAMETER to "bot@example.com",
        JIRA_PARAMETER to "jira",
        DENTALMESH_PARAMETER to "dentalmesh",
    )
    val jiraKeys = mapOf(JIRA_API_USER to "bot@example.com", JIRA_API_KEY to "jira")

    "returns both keys to a user with the CBCT segmentation permission" {
        service(bothKeys, cbctSegmentation = true).list() shouldBe
            jiraKeys + (DENTALMESH_API_KEY to "dentalmesh")
    }

    "hides the DentalMesh key from a user without the CBCT segmentation permission" {
        service(bothKeys, cbctSegmentation = false).list() shouldBe jiraKeys
    }

    "returns both keys to a root admin without the CBCT segmentation permission" {
        service(bothKeys, cbctSegmentation = false, root = true).list() shouldBe
            jiraKeys + (DENTALMESH_API_KEY to "dentalmesh")
    }

    "leaves out both Jira keys when the user or the token cannot be read from SSM" {
        service(bothKeys - JIRA_USER_PARAMETER, cbctSegmentation = true).list() shouldBe
            mapOf(DENTALMESH_API_KEY to "dentalmesh")
        service(bothKeys - JIRA_PARAMETER, cbctSegmentation = true).list() shouldBe
            mapOf(DENTALMESH_API_KEY to "dentalmesh")
    }
})
