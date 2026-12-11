package io.smileinspector.configservice.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Value
import io.smileinspector.configservice.storage.AccountMirrors
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.future.await
import software.amazon.awssdk.core.async.AsyncResponseTransformer
import software.amazon.awssdk.core.async.AsyncRequestBody
import software.amazon.awssdk.services.s3.S3AsyncClient
import software.amazon.awssdk.services.s3.model.CopyObjectRequest
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.HeadBucketRequest
import software.amazon.awssdk.services.s3.model.HeadObjectRequest
import software.amazon.awssdk.services.s3.model.NoSuchKeyException
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.model.S3Exception
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest
import java.io.InputStream
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant

private val logger = KotlinLogging.logger {}

/** make browsers save the file by url instead of rendering it */
private fun attachmentDisposition(s3key: String): String {
    val fileName = s3key.substringAfterLast('/')
    val encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20")
    return "attachment; filename*=UTF-8''$encoded"
}

@Singleton
class StorageService(
    private val asyncClient: S3AsyncClient,
    private val presigner: S3Presigner,
    @param:Value("\${aws.s3.bucket-name}") private val bucketName: String,
    @param:Value("\${aws.s3.urls-expiration-minutes}") private val expirationMinutes: Int,
    @param:Value("\${aws.s3.region:us-east-1}") private val bucketRegion: String,
    private val accountMirrors: AccountMirrors,
) {

    suspend fun ping() {
        asyncClient.headBucket(HeadBucketRequest.builder().bucket(bucketName).build()).await()
    }

    suspend fun uploadBytes(
        s3key: String,
        bytes: ByteArray,
        contentType: String,
        metadata: Map<String, String> = emptyMap(),
    ) {
        logger.debug { "Uploading raw bytes to S3: bucket=$bucketName key=$s3key contentType=$contentType" }

        val request = PutObjectRequest.builder()
            .bucket(bucketName)
            .key(s3key)
            .contentType(contentType)
            .contentLength(bytes.size.toLong())
            .metadata(metadata)
            .build()

        asyncClient.putObject(request, AsyncRequestBody.fromBytes(bytes)).await()
        logger.debug { "Successfully uploaded raw bytes to S3: key=$s3key" }
    }

    suspend fun generatePresignedUrl(s3key: String): String {
        logger.debug { "Generating pre-signed URL: bucket=$bucketName key=$s3key expiration=${expirationMinutes}m" }

        val getObjectRequest = GetObjectRequest.builder()
            .bucket(bucketName)
            .key(s3key)
            .responseContentDisposition(attachmentDisposition(s3key))
            .build()
        val presignRequest = GetObjectPresignRequest.builder()
            .signatureDuration(Duration.ofMinutes(expirationMinutes.toLong()))
            .getObjectRequest(getObjectRequest)
            .build()

        val presignedUrl = mirrored(presigner.presignGetObject(presignRequest).url())

        logger.debug { "Successfully generated pre-signed URL for key=$s3key" }
        return presignedUrl
    }

    suspend fun generatePresignedPutUrl(s3key: String, mimeType: String, expirationMinutes: Int): String {
        logger.debug { "Generating pre-signed PUT URL: bucket=$bucketName key=$s3key expiration=${expirationMinutes}m" }

        val putObjectRequest = PutObjectRequest.builder()
            .bucket(bucketName)
            .key(s3key)
            .contentType(mimeType)
            .build()
        val presignRequest = PutObjectPresignRequest.builder()
            .signatureDuration(Duration.ofMinutes(expirationMinutes.toLong()))
            .putObjectRequest(putObjectRequest)
            .build()

        val presignedUrl = mirrored(presigner.presignPutObject(presignRequest).url())
        logger.debug { "Successfully generated pre-signed PUT URL for key=$s3key" }
        return presignedUrl
    }

    private suspend fun mirrored(presignedUrl: URL): String =
        accountMirrors.mirroredUrl(presignedUrl, bucketName, bucketRegion)

    suspend fun headObject(s3key: String): StoredObjectHead? {
        val request = HeadObjectRequest.builder()
            .bucket(bucketName)
            .key(s3key)
            .build()

        return try {
            val response = asyncClient.headObject(request).await()
            StoredObjectHead(metadata = response.metadata(), lastModified = response.lastModified())
        } catch (error: Throwable) {
            if (isMissingObjectError(error)) null
            else throw error
        }
    }

    suspend fun getObjectInputStream(s3key: String): InputStream {
        logger.debug { "Opening S3 object input stream: bucket=$bucketName key=$s3key" }

        val request = GetObjectRequest.builder()
            .bucket(bucketName)
            .key(s3key)
            .build()

        return asyncClient.getObject(request, AsyncResponseTransformer.toBlockingInputStream()).await()
    }

    suspend fun copy(sourceKey: String, targetKey: String) {
        logger.debug { "Copying within S3: bucket=$bucketName from=$sourceKey to=$targetKey" }

        val request = CopyObjectRequest.builder()
            .sourceBucket(bucketName)
            .sourceKey(sourceKey)
            .destinationBucket(bucketName)
            .destinationKey(targetKey)
            .build()

        asyncClient.copyObject(request).await()
        logger.debug { "Successfully copied within S3: key=$targetKey" }
    }

    suspend fun deleteQuietly(s3key: String, context: String) {
        try {
            delete(s3key)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e) { "Failed to delete S3 object $s3key ($context)" }
        }
    }

    suspend fun delete(s3key: String) {
        logger.debug { "Deleting from S3: bucket=$bucketName key=$s3key" }

        val request = DeleteObjectRequest.builder()
            .bucket(bucketName)
            .key(s3key)
            .build()

        asyncClient.deleteObject(request).await()
        logger.debug { "Successfully deleted from S3: key=$s3key" }
    }

    private fun isMissingObjectError(error: Throwable): Boolean {
        return generateSequence(error) { it.cause }.any { cause ->
            cause is NoSuchKeyException || (cause is S3Exception && cause.statusCode() == 404)
        }
    }
}

data class StoredObjectHead(val metadata: Map<String, String>, val lastModified: Instant)
