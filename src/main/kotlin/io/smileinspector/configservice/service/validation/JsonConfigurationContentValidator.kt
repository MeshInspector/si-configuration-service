package io.smileinspector.configservice.service.validation

import com.fasterxml.jackson.core.json.JsonReadFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.json.JsonMapper
import io.smileinspector.configservice.exception.InvalidConfigurationContentException
import jakarta.inject.Singleton
import java.io.InputStream

private const val JSON_MIME_TYPE = "application/json"

@Singleton
class JsonConfigurationContentValidator : ConfigurationContentValidator {

    val relaxedJsonMapper: JsonMapper = JsonMapper.builder()
        .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS)
        .enable(JsonReadFeature.ALLOW_YAML_COMMENTS)
        .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
        .enable(JsonReadFeature.ALLOW_UNQUOTED_FIELD_NAMES)
        .enable(JsonReadFeature.ALLOW_LEADING_PLUS_SIGN_FOR_NUMBERS)
        .enable(JsonReadFeature.ALLOW_LEADING_DECIMAL_POINT_FOR_NUMBERS)
        .enable(JsonReadFeature.ALLOW_TRAILING_DECIMAL_POINT_FOR_NUMBERS)
        .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
        .build()

    override fun supports(mimeType: String): Boolean =
        mimeType.substringBefore(";").trim().lowercase() == JSON_MIME_TYPE

    fun readTree(inputStream: InputStream): JsonNode = relaxedJsonMapper.readTree(inputStream)

    override fun validateStream(mimeType: String, inputStream: InputStream) {
        var hasContent = false
        runCatching {
            relaxedJsonMapper.createParser(inputStream).use { parser ->
                hasContent = parser.nextToken() != null
                while (parser.nextToken() != null) { /* drain */ }
            }
        }.getOrElse { throw InvalidConfigurationContentException("Configuration content is not valid JSON", it) }
        if (!hasContent) throw InvalidConfigurationContentException("Configuration content is not valid JSON")
    }
}
