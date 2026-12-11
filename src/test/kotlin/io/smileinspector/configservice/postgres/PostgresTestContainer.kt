package io.smileinspector.configservice.postgres

import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

class PostgresTestContainer {

    val instance: PostgreSQLContainer<*> by lazy {
        PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName("configurations_test")
            .withUsername("postgres")
            .withPassword("postgres")
    }

    fun start(): Map<String, String> {
        if (!instance.isRunning) {
            instance.start()
        }

        System.setProperty("datasources.default.url", instance.jdbcUrl)
        System.setProperty("datasources.default.username", instance.username)
        System.setProperty("datasources.default.password", instance.password)

        return mapOf(
            "jdbcUrl" to instance.jdbcUrl,
            "username" to instance.username,
            "password" to instance.password
        )
    }
}
