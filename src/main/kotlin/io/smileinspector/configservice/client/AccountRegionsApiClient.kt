package io.smileinspector.configservice.client

import io.micronaut.http.annotation.Get
import io.micronaut.http.client.annotation.Client
import io.micronaut.retry.annotation.Retryable
import io.smileinspector.configservice.client.dto.AccountRegionsResponseDto

@Client(id = "users-api")
@Retryable(attempts = "3", delay = "100ms")
interface AccountRegionsApiClient {
    @Get("/v1/account-regions/current")
    suspend fun getCurrentAccountRegions(): AccountRegionsResponseDto
}
