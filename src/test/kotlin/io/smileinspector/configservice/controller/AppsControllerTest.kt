package io.smileinspector.configservice.controller

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.annotation.Value
import io.micronaut.context.env.Environment
import io.micronaut.core.type.Argument
import io.micronaut.http.HttpRequest
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.configservice.dto.AppResponseDto
import io.smileinspector.configservice.postgres.PostgresTestContainer
import io.smileinspector.configservice.s3.S3TestContainer
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import software.amazon.awssdk.services.dynamodb.model.BillingMode
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest
import software.amazon.awssdk.services.dynamodb.model.DeleteTableRequest
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement
import software.amazon.awssdk.services.dynamodb.model.KeyType
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest
import software.amazon.awssdk.services.dynamodb.model.ResourceNotFoundException
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType
import java.util.concurrent.CompletionException

@MicronautTest(transactional = false, environments = [Environment.TEST])
class AppsControllerTest(
    @param:Client("/") private val client: HttpClient,
    private val dynamoDb: DynamoDbAsyncClient,
    @param:Value("\${aws.dynamodb.app-versions-table}") private val tableName: String,
) : StringSpec() {

    companion object {
        private val postgresContainer = PostgresTestContainer()
        private val s3TestContainer = S3TestContainer()

        init {
            postgresContainer.start()
            s3TestContainer.start()
        }
    }

    init {
        beforeTest { recreateTable() }

        "returns the versions the release pipelines wrote" {
            putVersion("SmileInspector", "1.2.3.4", "2026-11-02T10:00:00Z")
            putVersion("SmileInspectorViewer", "2.0.0.1", null)

            val apps = listApps()

            apps.map { it.appName } shouldBe listOf("SmileInspector", "SmileInspectorViewer")
            apps.first { it.appName == "SmileInspector" }.latestVersion shouldBe "1.2.3.4"
            apps.first { it.appName == "SmileInspector" }.updatedAt shouldBe "2026-11-02T10:00:00Z"
            apps.first { it.appName == "SmileInspectorViewer" }.updatedAt shouldBe null
        }

        "returns an empty list while no pipeline has reported yet" {
            listApps() shouldBe emptyList()
        }
    }

    private fun recreateTable() {
        runCatching {
            dynamoDb.deleteTable(DeleteTableRequest.builder().tableName(tableName).build()).join()
        }.onFailure {
            if (it !is CompletionException || it.cause !is ResourceNotFoundException) throw it
        }
        dynamoDb.createTable(
            CreateTableRequest.builder()
                .tableName(tableName)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(
                    AttributeDefinition.builder().attributeName("appName").attributeType(ScalarAttributeType.S).build()
                )
                .keySchema(
                    KeySchemaElement.builder().attributeName("appName").keyType(KeyType.HASH).build()
                )
                .build()
        ).join()
    }

    private fun putVersion(appName: String, version: String, updatedAt: String?) {
        val item = buildMap {
            put("appName", AttributeValue.fromS(appName))
            put("latestVersion", AttributeValue.fromS(version))
            updatedAt?.let { put("updatedAt", AttributeValue.fromS(it)) }
        }
        dynamoDb.putItem(PutItemRequest.builder().tableName(tableName).item(item).build()).join()
    }

    private fun listApps(): List<AppResponseDto> =
        client.toBlocking().retrieve(
            HttpRequest.GET<Any>("/v1/apps"),
            Argument.listOf(AppResponseDto::class.java),
        )
}
