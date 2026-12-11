package io.smileinspector.configservice.service.upload

/**
 * Payload embedded in the signed uploadToken.
 * All fields are primitives to keep JSON serialization trivial.
 */
data class UploadToken(
    val s3key: String,
    val appName: String,
    val configName: String,
    val version: String,
    val mimeType: String,
    val type: String,                      // ConfigurationType.name()
    val accountUid: String?,               // UUID.toString() or null
    val userUid: String?,                  // UUID.toString() or null
    val expiresAtEpochMilli: Long,
    val existingConfigUid: String? = null, // non-null for update flow, null for create
    val configurationSetUid: String? = null,
)
