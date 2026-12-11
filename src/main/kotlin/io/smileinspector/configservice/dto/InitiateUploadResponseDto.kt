package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable
import java.time.Instant

@Serdeable
data class InitiateUploadResponseDto(
    val uploadToken: String,
    val presignedUrl: String,
    val expiresAt: Instant,
)
