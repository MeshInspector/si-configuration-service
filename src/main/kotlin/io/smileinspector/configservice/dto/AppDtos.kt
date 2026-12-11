package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable

@Serdeable
data class AppResponseDto(
    val appName: String,
    val latestVersion: String,
    val updatedAt: String?,
)
