package io.smileinspector.configservice.client.dto

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable

@Serdeable
@Introspected
data class AccountRegionsResponseDto(
    val mirroredRegions: Map<String, String> = emptyMap(),
)
