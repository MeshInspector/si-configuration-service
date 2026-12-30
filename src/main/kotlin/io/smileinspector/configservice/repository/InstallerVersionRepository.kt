package io.smileinspector.configservice.repository

import io.micronaut.context.annotation.Value
import io.smileinspector.configservice.model.InstallerFile
import io.smileinspector.configservice.model.InstallerStatus
import io.smileinspector.configservice.model.InstallerVersion
import io.smileinspector.configservice.model.InstallerVersionPage
import io.smileinspector.configservice.model.InstallerVersionState
import jakarta.inject.Singleton
import kotlinx.coroutines.future.await
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException
import software.amazon.awssdk.services.dynamodb.model.QueryRequest
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest
import java.time.Instant
import java.util.Base64

private const val PARTITION = "APP#SmileInspector"
private const val VERSION_PREFIX = "VERSION#"
private const val PUBLISHED_AT_INDEX = "publishedAt-index"
private val CREATED_ATTRIBUTES = setOf("createdBy", "createdAt")

@Singleton
class InstallerVersionRepository(
    private val dynamoDb: DynamoDbAsyncClient,
    @param:Value("\${aws.dynamodb.app-installers-table}") private val tableName: String,
) {

    val isConfigured: Boolean get() = tableName.isNotBlank()

    suspend fun listStates(): List<InstallerVersionState> {
        val states = mutableListOf<InstallerVersionState>()
        var startKey: Map<String, AttributeValue>? = null
        do {
            val response = dynamoDb.query(
                QueryRequest.builder()
                    .tableName(tableName)
                    .consistentRead(true)
                    .keyConditionExpression("pk = :pk AND begins_with(sk, :prefix)")
                    .projectionExpression("#version, #tag, #status")
                    .expressionAttributeNames(mapOf("#version" to "version", "#tag" to "tag", "#status" to "status"))
                    .expressionAttributeValues(mapOf(":pk" to pk, ":prefix" to string(VERSION_PREFIX)))
                    .exclusiveStartKey(startKey)
                    .build()
            ).await()
            response.items().mapTo(states) {
                InstallerVersionState(it.text("version"), it.text("tag"), InstallerStatus.valueOf(it.text("status")))
            }
            startKey = response.lastEvaluatedKey().takeIf { response.hasLastEvaluatedKey() && it.isNotEmpty() }
        } while (startKey != null)
        return states
    }

    suspend fun saveReady(version: InstallerVersion): Boolean = unlessConditionFails {
        val attributes = version.toAttributes()
        dynamoDb.updateItem(
            UpdateItemRequest.builder()
                .tableName(tableName)
                .key(mapOf("pk" to pk, "sk" to sk(version.version)))
                .updateExpression(
                    attributes.keys.joinToString(prefix = "SET ") { name ->
                        if (name in CREATED_ATTRIBUTES) "#$name = if_not_exists(#$name, :$name)" else "#$name = :$name"
                    }
                )
                .conditionExpression("attribute_not_exists(pk) OR #status = :expired")
                .expressionAttributeNames(attributes.keys.associateBy { "#$it" })
                .expressionAttributeValues(
                    attributes.mapKeys { ":${it.key}" } + (":expired" to string(InstallerStatus.EXPIRED.name))
                )
                .build()
        ).await()
    }

    suspend fun markExpired(version: String, actor: String, at: Instant): Boolean = unlessConditionFails {
        dynamoDb.updateItem(
            UpdateItemRequest.builder()
                .tableName(tableName)
                .key(mapOf("pk" to pk, "sk" to sk(version)))
                .updateExpression("SET #status = :expired, updatedBy = :actor, updatedAt = :at")
                .conditionExpression("#status = :ready")
                .expressionAttributeNames(mapOf("#status" to "status"))
                .expressionAttributeValues(
                    mapOf(
                        ":expired" to string(InstallerStatus.EXPIRED.name),
                        ":ready" to string(InstallerStatus.READY.name),
                        ":actor" to string(actor),
                        ":at" to string(at.toString()),
                    )
                )
                .build()
        ).await()
    }

    suspend fun findPage(limit: Int, cursor: String?): InstallerVersionPage {
        val response = dynamoDb.query(
            QueryRequest.builder()
                .tableName(tableName)
                .indexName(PUBLISHED_AT_INDEX)
                .keyConditionExpression("pk = :pk")
                .expressionAttributeValues(mapOf(":pk" to pk))
                .scanIndexForward(false)
                .limit(limit)
                .exclusiveStartKey(cursor?.let { decodeCursor(it) })
                .build()
        ).await()
        val lastKey = response.lastEvaluatedKey().takeIf { response.hasLastEvaluatedKey() && it.isNotEmpty() }
        return InstallerVersionPage(response.items().map { it.toVersion() }, lastKey?.let(::encodeCursor))
    }

    private suspend fun unlessConditionFails(write: suspend () -> Unit): Boolean =
        try {
            write()
            true
        } catch (_: ConditionalCheckFailedException) {
            false
        }

    private fun InstallerVersion.toAttributes(): Map<String, AttributeValue> = mapOf(
        "version" to string(version),
        "tag" to string(tag),
        "status" to string(status.name),
        "publishedAt" to string(publishedAt.toString()),
        "commit" to string(commit),
        "files" to AttributeValue.fromL(files.map {
            AttributeValue.fromM(
                mapOf(
                    "platform" to string(it.platform),
                    "name" to string(it.name),
                    "key" to string(it.key),
                    "size" to AttributeValue.fromN(it.size.toString()),
                    "sha256" to string(it.sha256),
                )
            )
        }),
        "createdBy" to string(createdBy),
        "createdAt" to string(createdAt.toString()),
        "updatedBy" to string(updatedBy),
        "updatedAt" to string(updatedAt.toString()),
    )

    private fun Map<String, AttributeValue>.toVersion() = InstallerVersion(
        version = text("version"),
        tag = text("tag"),
        status = InstallerStatus.valueOf(text("status")),
        publishedAt = Instant.parse(text("publishedAt")),
        commit = text("commit"),
        files = getValue("files").l().map { it.m() }.map {
            InstallerFile(
                platform = it.text("platform"),
                name = it.text("name"),
                key = it.text("key"),
                size = it.getValue("size").n().toLong(),
                sha256 = it.text("sha256"),
            )
        },
        createdBy = text("createdBy"),
        createdAt = Instant.parse(text("createdAt")),
        updatedBy = text("updatedBy"),
        updatedAt = Instant.parse(text("updatedAt")),
    )

    private fun encodeCursor(key: Map<String, AttributeValue>): String =
        Base64.getUrlEncoder().withoutPadding()
            .encodeToString("${key.text("publishedAt")}|${key.text("sk")}".toByteArray())

    private fun decodeCursor(cursor: String): Map<String, AttributeValue> {
        val parts = runCatching { String(Base64.getUrlDecoder().decode(cursor)).split("|") }.getOrDefault(emptyList())
        require(parts.size == 2 && parts.all { it.isNotEmpty() }) { "Invalid cursor" }
        return mapOf("pk" to pk, "publishedAt" to string(parts[0]), "sk" to string(parts[1]))
    }

    private val pk = string(PARTITION)
    private fun sk(version: String) = string("$VERSION_PREFIX$version")
    private fun string(value: String) = AttributeValue.fromS(value)
    private fun Map<String, AttributeValue>.text(name: String): String = getValue(name).s()
}
