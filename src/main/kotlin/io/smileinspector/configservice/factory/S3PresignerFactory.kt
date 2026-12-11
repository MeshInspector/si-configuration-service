package io.smileinspector.configservice.factory

import io.micronaut.context.annotation.Factory
import jakarta.inject.Singleton
import software.amazon.awssdk.services.s3.presigner.S3Presigner

@Factory
class S3PresignerFactory {

    @Singleton
    fun s3Presigner(): S3Presigner {
        return S3Presigner.create()
    }

}
