package io.smileinspector.configservice.service.validation

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.smileinspector.configservice.exception.InvalidConfigurationContentException
import java.io.ByteArrayInputStream

class JsonConfigurationContentValidatorTest : StringSpec({
    val validator = JsonConfigurationContentValidator()

    fun validate(json: String) =
        validator.validateStream("application/json", ByteArrayInputStream(json.toByteArray()))

    fun validate(bytes: ByteArray) =
        validator.validateStream("application/json", ByteArrayInputStream(bytes))

    "supports returns true for application/json" {
        validator.supports("application/json") shouldBe true
    }

    "supports returns true for application/json with charset param" {
        validator.supports("application/json; charset=utf-8") shouldBe true
    }

    "supports returns false for non-json mime types" {
        validator.supports("application/octet-stream") shouldBe false
        validator.supports("text/plain") shouldBe false
        validator.supports("text/yaml") shouldBe false
    }

    "validate passes for valid json object" {
        validate("""{"key":"value","num":42}""")
    }

    "validate passes for valid json array" {
        validate("""[1,2,3]""")
    }

    "validate passes for json with java and yaml comments" {
        validate(
            """
            {
              // java comment
              /* block comment */
              # yaml comment
              "key": "value"
            }
            """.trimIndent()
        )
    }

    "validate passes for json with single-quoted strings" {
        validate("""{'key':'value'}""")
    }

    "validate passes for json with unquoted field names" {
        validate("""{key:"value",nested:{child:true}}""")
    }

    "validate passes for json with trailing comma" {
        validate("""{"key":"value",}""")
    }

    "validate passes for json with leading decimal point" {
        validate("""{"ratio":.5}""")
    }

    "validate passes for json with trailing decimal point" {
        validate("""{"whole":5.}""")
    }

    "validate passes for json with leading plus sign" {
        validate("""{"value":+1}""")
    }

    "validate throws for completely invalid content" {
        shouldThrow<InvalidConfigurationContentException> {
            validate("not json at all")
        }
    }

    "validate throws for unclosed braces" {
        shouldThrow<InvalidConfigurationContentException> {
            validate("""{"key":"value" """)
        }
    }

    "validate throws for hex numbers which are not supported" {
        shouldThrow<InvalidConfigurationContentException> {
            validate("""{"hex":0xdecaf}""")
        }
    }

    "validate throws for empty content" {
        shouldThrow<InvalidConfigurationContentException> {
            validate(ByteArray(0))
        }
    }
})
