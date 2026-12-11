package io.smileinspector.configservice.util

private const val EFFECTIVE_CONFIGURATION_PREFIX = "effective-configurations"

fun buildEffectiveConfigurationObjectKey(
    strategy: String,
    strategyVersion: Int,
    appName: String,
    configName: String,
    mergeInputHash: String,
): String = "$EFFECTIVE_CONFIGURATION_PREFIX/$strategy/v$strategyVersion/$appName/$configName/$mergeInputHash.json"
