package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable

@Serdeable
data class DeleteResponseDto(
    val overallCount: Int,
    val deletedCount: Int,
    val failedCount: Int
)

data class DeleteStatusDto(
    val s3KeyList: List<String> = emptyList(),
    val failedKeysCount: Int = 0,
)
