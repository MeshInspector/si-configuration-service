package io.smileinspector.configservice.s3

import org.testcontainers.containers.localstack.LocalStackContainer
import org.testcontainers.utility.DockerImageName
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class S3TestContainer {
    companion object {
        private const val LOCALSTACK_IMAGE = "localstack/localstack:4.14.0"
        private val containerCounter = AtomicInteger(0)
        private val containers = ConcurrentHashMap<String, LocalStackContainer>()
    }

    private val containerId = containerCounter.incrementAndGet().toString()

    val instance: LocalStackContainer by lazy {
        containers.computeIfAbsent(containerId) {
            LocalStackContainer(DockerImageName.parse(LOCALSTACK_IMAGE))
                .withServices(LocalStackContainer.Service.S3, LocalStackContainer.Service.DYNAMODB)
                .withStartupTimeout(Duration.ofMinutes(2))
        }
    }

    fun start(): Map<String, String> {
        if (!instance.isRunning) {
            instance.start()
        }

        val endpoint = "http://${instance.host}:${instance.getMappedPort(4566)}"
        System.setProperty("s3.endpoint", endpoint)
        System.setProperty("dynamodb.endpoint", endpoint)
        System.setProperty("aws.region", instance.region)
        System.setProperty("aws.access-key", instance.accessKey)
        System.setProperty("aws.secret-key", instance.secretKey)

        return mapOf(
            "endpoint" to endpoint,
            "region" to instance.region,
            "accessKey" to instance.accessKey,
            "secretKey" to instance.secretKey
        )
    }

}
