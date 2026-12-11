package io.smileinspector.configservice.repository

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.configservice.postgres.PostgresTestContainer
import java.sql.Timestamp
import javax.sql.DataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

@MicronautTest(transactional = false, environments = [Environment.TEST])
class EffectiveConfigurationRepositoryUpsertTest(
    private val repository: EffectiveConfigurationRepository,
    private val dataSource: DataSource,
) : StringSpec() {

    companion object {
        private val SHA_A = "a".repeat(64)
        private val SHA_B = "b".repeat(64)
        private val postgresContainer = PostgresTestContainer()

        init {
            postgresContainer.start()
        }
    }

    private data class StoredRow(
        val requestedMaxVersion: List<Int>,
        val contentSha256: String,
        val modifiedAt: Timestamp,
        val xmax: Long,
    )

    init {
        beforeEach { repository.deleteAll() }
        afterEach { repository.deleteAll() }

        "first upsert inserts the row" {
            upsert(objectKey = "k1", requestedMaxVersion = intArrayOf(1, 0, 0, 0)) shouldBe 1

            val rows = rows("k1")
            rows.size shouldBe 1
            rows.single().requestedMaxVersion shouldBe listOf(1, 0, 0, 0)
        }

        "repeating the same upsert neither updates nor locks the existing row" {
            upsert(objectKey = "k2", requestedMaxVersion = intArrayOf(1, 0, 0, 0))
            val before = rows("k2").single()

            upsert(objectKey = "k2", requestedMaxVersion = intArrayOf(1, 0, 0, 0)) shouldBe 0

            val after = rows("k2").single()
            after.modifiedAt shouldBe before.modifiedAt
            after.xmax shouldBe 0L
        }

        "a lower requested version leaves the stored one untouched" {
            upsert(objectKey = "k3", requestedMaxVersion = intArrayOf(2, 0, 0, 0), contentSha256 = SHA_A)

            upsert(objectKey = "k3", requestedMaxVersion = intArrayOf(1, 9, 0, 0), contentSha256 = SHA_B) shouldBe 0

            val row = rows("k3").single()
            row.requestedMaxVersion shouldBe listOf(2, 0, 0, 0)
            row.contentSha256 shouldBe SHA_A
            row.xmax shouldBe 0L
        }

        "a higher requested version updates the row" {
            upsert(objectKey = "k4", requestedMaxVersion = intArrayOf(1, 0, 0, 0), contentSha256 = SHA_A)
            val before = rows("k4").single()

            upsert(objectKey = "k4", requestedMaxVersion = intArrayOf(1, 16, 0, 349), contentSha256 = SHA_B) shouldBe 1

            val after = rows("k4").single()
            after.requestedMaxVersion shouldBe listOf(1, 16, 0, 349)
            after.contentSha256 shouldBe SHA_B
            (after.modifiedAt >= before.modifiedAt) shouldBe true
        }

        "a different object key gets its own row" {
            upsert(objectKey = "k5a", requestedMaxVersion = intArrayOf(1, 0, 0, 0))
            upsert(objectKey = "k5b", requestedMaxVersion = intArrayOf(1, 0, 0, 0)) shouldBe 1

            rows("k5a").size shouldBe 1
            rows("k5b").size shouldBe 1
        }


        "concurrent upserts of the same key end with one row at the highest version" {
            coroutineScope {
                (1..20).map { build ->
                    async(Dispatchers.IO) {
                        upsert(objectKey = "k7", requestedMaxVersion = intArrayOf(1, 0, 0, build))
                    }
                }.awaitAll()
            }

            val rows = rows("k7")
            rows.size shouldBe 1
            rows.single().requestedMaxVersion shouldBe listOf(1, 0, 0, 20)
        }
    }

    private suspend fun upsert(
        objectKey: String,
        requestedMaxVersion: IntArray,
        contentSha256: String = SHA_A,
    ): Int = repository.upsertByKey(
        strategy = "json-merge",
        strategyVersion = 1,
        appName = "upsertApp",
        configName = "upsertCfg",
        objectKey = objectKey,
        mimeType = "application/json",
        contentSha256 = contentSha256,
        requestedMaxVersion = requestedMaxVersion,
        resolvedVersion = intArrayOf(1, 0, 0, 0),
        defaultSourceUid = null,
        accountSourceUid = null,
        userSourceUid = null,
    )

    private suspend fun rows(objectKey: String): List<StoredRow> = query(
        "SELECT requested_max_version, content_sha256, modified_at, xmax::text::bigint AS xmax " +
            "FROM effective_configurations WHERE object_key = ?",
        objectKey,
    ) { rs ->
        StoredRow(
            requestedMaxVersion = (rs.getArray("requested_max_version").array as Array<*>).map { (it as Number).toInt() },
            contentSha256 = rs.getString("content_sha256"),
            modifiedAt = rs.getTimestamp("modified_at"),
            xmax = rs.getLong("xmax"),
        )
    }


    private suspend fun <T> query(sql: String, param: String, map: (java.sql.ResultSet) -> T): List<T> =
        withContext(Dispatchers.IO) {
            DelegatingDataSource.unwrapDataSource(dataSource).connection.use { connection ->
                connection.prepareStatement(sql).use { statement ->
                    statement.setString(1, param)
                    statement.executeQuery().use { rs ->
                        generateSequence { if (rs.next()) map(rs) else null }.toList()
                    }
                }
            }
        }
}
