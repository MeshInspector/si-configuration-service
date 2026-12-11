package io.smileinspector.configservice.service

import io.micronaut.context.annotation.Value
import io.smileinspector.configservice.dto.AppResponseDto
import jakarta.inject.Singleton
import kotlinx.coroutines.future.await
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient
import software.amazon.awssdk.services.dynamodb.model.ScanRequest

@Singleton
class AppService(
    private val dynamoDb: DynamoDbAsyncClient,
    @param:Value("\${aws.dynamodb.app-versions-table}") private val tableName: String,
) {

    suspend fun list(): List<AppResponseDto> =
        dynamoDb.scan(ScanRequest.builder().tableName(tableName).build()).await()
            .items()
            .map {
                AppResponseDto(
                    appName = it.getValue("appName").s(),
                    latestVersion = it.getValue("latestVersion").s(),
                    updatedAt = it["updatedAt"]?.s(),
                )
            }
            .sortedBy { it.appName }
}
