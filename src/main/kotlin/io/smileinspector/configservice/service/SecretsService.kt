package io.smileinspector.configservice.service

import io.micronaut.context.annotation.Value
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.config.SsmSecret
import jakarta.inject.Singleton
import software.amazon.awssdk.services.ssm.SsmAsyncClient
import java.time.Duration

const val JIRA_API_USER = "jira_api_user"
const val JIRA_API_KEY = "jira_api_key"
const val DENTALMESH_API_KEY = "dentalmesh_api_key"

@Singleton
class SecretsService(
    ssmAsyncClient: SsmAsyncClient,
    private val userSecurityContext: UserSecurityContext,
    @param:Value("\${secrets.jira-user-parameter}") jiraUserParameter: String,
    @param:Value("\${secrets.jira-api-key-parameter}") jiraParameter: String,
    @param:Value("\${secrets.dentalmesh-api-key-parameter}") dentalMeshParameter: String,
    @param:Value("\${secrets.cache-time}") cacheTime: Duration,
) {

    private val jiraUser = SsmSecret(ssmAsyncClient, jiraUserParameter, cacheTime)
    private val jiraApiKey = SsmSecret(ssmAsyncClient, jiraParameter, cacheTime)
    private val dentalMeshApiKey = SsmSecret(ssmAsyncClient, dentalMeshParameter, cacheTime)

    suspend fun list(): Map<String, String> = buildMap {
        val user = jiraUser.get()
        val apiKey = jiraApiKey.get()
        if (user != null && apiKey != null) {
            put(JIRA_API_USER, user)
            put(JIRA_API_KEY, apiKey)
        }
        if (userSecurityContext.hasCbctSegmentationPermission() || userSecurityContext.hasRootPermission()) {
            dentalMeshApiKey.get()?.let { put(DENTALMESH_API_KEY, it) }
        }
    }
}
