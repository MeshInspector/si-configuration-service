package io.smileinspector.configservice.service.upload

import com.fasterxml.jackson.databind.json.JsonMapper
import io.micronaut.context.annotation.Value
import io.smileinspector.configservice.exception.InvalidUploadTokenException
import jakarta.inject.Singleton
import java.time.Instant
import java.util.Base64
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val ALGORITHM = "HmacSHA256"
private val BASE64 = Base64.getUrlEncoder().withoutPadding()
private val BASE64_DECODER = Base64.getUrlDecoder()

@Singleton
class UploadTokenService(
    @Value("\${app.upload.signing-secret}") signingSecret: String,
) {
    private val secretKeySpec = SecretKeySpec(signingSecret.toByteArray(Charsets.UTF_8), ALGORITHM)
    private val objectMapper = JsonMapper.builder().build().apply { findAndRegisterModules() }

    fun sign(token: UploadToken): String {
        val payload = BASE64.encodeToString(objectMapper.writeValueAsBytes(token))
        val signature = BASE64.encodeToString(hmac(payload))
        return "$payload.$signature"
    }

    fun verify(uploadToken: String): UploadToken {
        val parts = uploadToken.split(".")
        if (parts.size != 2) throw InvalidUploadTokenException("Malformed upload token")

        val (payload, signature) = parts
        val expectedSignature = BASE64.encodeToString(hmac(payload))

        if (!constantTimeEquals(expectedSignature, signature)) {
            throw InvalidUploadTokenException("Upload token signature is invalid")
        }

        val token = runCatching {
            objectMapper.readValue(BASE64_DECODER.decode(payload), UploadToken::class.java)
        }.getOrElse {
            throw InvalidUploadTokenException("Upload token payload is malformed", it)
        }

        if (Instant.ofEpochMilli(token.expiresAtEpochMilli).isBefore(Instant.now())) {
            throw InvalidUploadTokenException("Upload token has expired")
        }

        return token
    }

    private fun hmac(data: String): ByteArray {
        val mac = Mac.getInstance(ALGORITHM)
        mac.init(secretKeySpec)
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
    }

    // Prevent timing attacks — MessageDigest.isEqual is constant-time regardless of length
    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
}
