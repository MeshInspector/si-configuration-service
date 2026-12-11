package io.smileinspector.configservice.mock

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Replaces
import io.smileinspector.configservice.client.AccountRegionsApiClient
import io.smileinspector.configservice.client.dto.AccountRegionsResponseDto
import jakarta.inject.Singleton

@Factory
class MockAccountRegionsApiClientFactory {

    @Singleton
    @Replaces(AccountRegionsApiClient::class)
    fun accountRegionsApiClient(): AccountRegionsApiClient = object : AccountRegionsApiClient {
        override suspend fun getCurrentAccountRegions() = AccountRegionsResponseDto()
    }
}
