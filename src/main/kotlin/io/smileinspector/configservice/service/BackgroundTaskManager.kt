package io.smileinspector.configservice.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.scheduling.TaskExecutors
import jakarta.inject.Named
import jakarta.inject.Singleton
import java.util.concurrent.ExecutorService
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

@Singleton
class BackgroundTaskManager(
    @param:Named(TaskExecutors.IO) ioExecutor: ExecutorService,
) : CoroutineScope {
    private val supervisor = SupervisorJob()
    override val coroutineContext: CoroutineContext = ioExecutor.asCoroutineDispatcher() + supervisor

    fun runBackground(task: suspend CoroutineScope.() -> Unit) {
        launch {
            try {
                task()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error(e) { "Background task failed" }
            }
        }
    }

    /** For testing only: suspend until all in-flight tasks finish. */
    suspend fun awaitPendingWrites() {
        coroutineContext.job.children.toList().joinAll()
    }
}
