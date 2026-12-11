package io.smileinspector.configservice.service.upload

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.smileinspector.configservice.exception.InvalidUploadTokenException
import java.time.Instant

class UploadTokenServiceTest : StringSpec({
    val service = UploadTokenService("test-signing-secret-long-enough")

    fun validToken(expiresAt: Instant = Instant.now().plusSeconds(300)) = UploadToken(
        s3key = "configurations/myApp/1.1.1.1/default/configName",
        appName = "myApp",
        configName = "configName",
        version = "1.1.1.1",
        mimeType = "application/json",
        type = "DEFAULT",
        accountUid = null,
        userUid = null,
        expiresAtEpochMilli = expiresAt.toEpochMilli(),
    )

    "sign produces a two-part dot-separated token" {
        val uploadToken = service.sign(validToken())
        uploadToken.count { it == '.' } shouldBe 1
    }

    "sign encodes token as base64url without padding" {
        val uploadToken = service.sign(validToken())
        uploadToken shouldNotBe null
        // base64url uses - and _ instead of + and /, no '=' padding
        uploadToken.contains('+') shouldBe false
        uploadToken.contains('/') shouldBe false
        uploadToken.contains('=') shouldBe false
    }

    "verify correctly round-trips a signed token" {
        val token = validToken()
        val uploadToken = service.sign(token)
        val decoded = service.verify(uploadToken)
        decoded shouldBe token
    }

    "verify correctly round-trips a token with non-null userUid" {
        val token = validToken().copy(
            type = "USER",
            userUid = "00000000-0000-0000-0000-000000000001",
        )
        val decoded = service.verify(service.sign(token))
        decoded shouldBe token
    }

    "verify throws for expired token" {
        val expiredToken = validToken(expiresAt = Instant.now().minusSeconds(60))
        val uploadToken = service.sign(expiredToken)
        val ex = shouldThrow<InvalidUploadTokenException> { service.verify(uploadToken) }
        ex.message shouldContain "expired"
    }

    "verify throws for tampered payload" {
        val uploadToken = service.sign(validToken())
        val (payload, sig) = uploadToken.split(".")
        // flip the last char of payload
        val tampered = payload.dropLast(1) + if (payload.last() == 'A') 'B' else 'A'
        val ex = shouldThrow<InvalidUploadTokenException> { service.verify("$tampered.$sig") }
        ex.message shouldContain "signature"
    }

    "verify throws for tampered signature" {
        val uploadToken = service.sign(validToken())
        val (payload, sig) = uploadToken.split(".")
        val tampered = sig.dropLast(1) + if (sig.last() == 'A') 'B' else 'A'
        val ex = shouldThrow<InvalidUploadTokenException> { service.verify("$payload.$tampered") }
        ex.message shouldContain "signature"
    }

    "verify throws for token with no dot separator" {
        val ex = shouldThrow<InvalidUploadTokenException> { service.verify("nodotinhere") }
        ex.message shouldContain "Malformed"
    }

    "verify throws for token with too many parts" {
        val ex = shouldThrow<InvalidUploadTokenException> { service.verify("a.b.c") }
        ex.message shouldContain "Malformed"
    }

    "verify throws for token with non-base64 payload" {
        // Signature check runs first; the token is still rejected
        shouldThrow<InvalidUploadTokenException> { service.verify("not!base64.anysig") }
    }

    "two different secrets produce different signatures" {
        val token = validToken()
        val id1 = UploadTokenService("secret-one").sign(token)
        val id2 = UploadTokenService("secret-two").sign(token)
        id1.split(".")[1] shouldNotBe id2.split(".")[1]
    }

    "token signed with one secret fails verify on another secret" {
        val token = validToken()
        val uploadToken = UploadTokenService("secret-one").sign(token)
        shouldThrow<InvalidUploadTokenException> {
            UploadTokenService("secret-two").verify(uploadToken)
        }
    }
})
