package io.smileinspector.configservice.storage

import io.micronaut.context.annotation.Value
import io.smileinspector.configservice.service.isMissingObjectError
import jakarta.inject.Singleton
import kotlinx.coroutines.future.await
import software.amazon.awssdk.core.async.AsyncResponseTransformer
import software.amazon.awssdk.services.s3.S3AsyncClient
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.HeadObjectRequest
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request

private const val RELEASES_PREFIX = "releases/"

/** The bucket the CI of SI publishes signed installers to. The service only reads it. */
@Singleton
class InstallerStorage(
    private val s3: S3AsyncClient,
    @param:Value("\${aws.installers.bucket-name}") private val bucketName: String,
) {

    val isConfigured: Boolean get() = bucketName.isNotBlank()

    fun releasePrefix(tag: String): String = "$RELEASES_PREFIX$tag/"

    /** The folders under releases/, not the files in them: one request per thousand releases. */
    suspend fun listReleaseTags(): List<String> {
        val tags = mutableListOf<String>()
        var token: String? = null
        do {
            val response = s3.listObjectsV2(
                ListObjectsV2Request.builder()
                    .bucket(bucketName)
                    .prefix(RELEASES_PREFIX)
                    .delimiter("/")
                    .continuationToken(token)
                    .build()
            ).await()
            response.commonPrefixes().mapTo(tags) { it.prefix().removePrefix(RELEASES_PREFIX).removeSuffix("/") }
            token = response.nextContinuationToken()
        } while (token != null)
        return tags
    }

    suspend fun readManifest(tag: String): ByteArray? = nullIfMissing {
        val request = GetObjectRequest.builder().bucket(bucketName).key("${releasePrefix(tag)}manifest.json").build()
        s3.getObject(request, AsyncResponseTransformer.toBytes()).await().asByteArray()
    }

    suspend fun sizeOf(key: String): Long? = nullIfMissing {
        s3.headObject(HeadObjectRequest.builder().bucket(bucketName).key(key).build()).await().contentLength()
    }

    private suspend fun <T> nullIfMissing(request: suspend () -> T): T? =
        try {
            request()
        } catch (error: Exception) {
            if (isMissingObjectError(error)) null else throw error
        }
}
