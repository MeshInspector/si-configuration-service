package io.smileinspector.configservice.util

import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.model.ConfigurationScope

private const val S3_KEY_PREFIX = "configurations"

fun buildS3Key(
    version: String,
    scope: ConfigurationScope,
    appName: String,
    configName: String,
): String {
    val scopePath = when (scope.type) {
        ConfigurationType.DEFAULT -> scope.type.value
        ConfigurationType.ACCOUNT -> "${scope.type.value}/${scope.accountUid}"
        ConfigurationType.USER -> "${scope.type.value}/${scope.userUid}"
    }
    return "$S3_KEY_PREFIX/$appName/$version/$scopePath/$configName"
}
