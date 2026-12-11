package io.smileinspector.configservice.service.validation

import java.io.InputStream

interface ConfigurationContentValidator {
    fun supports(mimeType: String): Boolean
    fun validateStream(mimeType: String, inputStream: InputStream)
}
