package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable

@Serdeable
data class InitiateUpdateUploadRequestDto(
    val mimeType: String,
)
