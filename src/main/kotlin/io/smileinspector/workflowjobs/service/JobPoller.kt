package io.smileinspector.workflowjobs.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Property
import io.micronaut.scheduling.annotation.Scheduled
import io.smileinspector.workflowjobs.entity.IdempotencyRecord
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.exception.DentalMeshRateLimitedException
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.repository.IdempotencyRepository
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.time.Duration
import java.time.Instant

private val logger = KotlinLogging.logger {}

private const val LOCK_SCOPE = "poller"

@Singleton
open class JobPoller(
    private val workflowJobRepository: WorkflowJobRepository,
    private val idempotencyRepository: IdempotencyRepository,
    private val cbctSegmentationJobService: CbctSegmentationJobService,
    private val workflowJobService: WorkflowJobService,
    @param:Property(name = "dentalmesh.poll-interval") private val pollInterval: Duration,
    @param:Property(name = "dentalmesh.max-requests-per-second") private val maxRequestsPerSecond: Int,
    @param:Property(name = "jobs.created-timeout") private val createdTimeout: Duration,
    @param:Property(name = "jobs.started-timeout") private val startedTimeout: Duration
) {

    private val lockDuration: Duration get() = pollInterval.minusSeconds(1)

    @Scheduled(initialDelay = "\${dentalmesh.poll-interval}", fixedDelay = "\${dentalmesh.poll-interval}")
    open fun poll() = runBlocking {
        if (tryTakePollerLock()) {
            syncAll()
        }
    }

    // Not released on purpose: other instances skip polling until the lock expires.
    private suspend fun tryTakePollerLock(): Boolean = idempotencyRepository.claim(
        IdempotencyRecord.claim(LOCK_SCOPE, POLLER_DENTALMESH, "", lockDuration)
    )

    open suspend fun syncAll() {
        val deadline = Instant.now() + lockDuration
        syncDentalMesh(deadline)
        chargeCompleted(deadline)
        failTimedOut(deadline)
    }

    // Returns only after the submits it started are finished.
    private suspend fun syncDentalMesh(deadline: Instant) = coroutineScope {
        val delayBetweenRequestsMillis = 1000L / maxRequestsPerSecond

        for (job in workflowJobRepository.findPolling(POLLER_DENTALMESH).shuffled()) {
            if (Instant.now() >= deadline) {
                logger.warn { "The lock expired before every CBCT job was polled, the rest waits for the next poll" }
                return@coroutineScope
            }
            try {
                cbctSegmentationJobService.sync(job, this)
            } catch (exception: DentalMeshRateLimitedException) {
                logger.warn(exception) { "DentalMesh is rate limiting, the rest waits for the next poll" }
                return@coroutineScope
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                logger.warn(exception) { "Could not sync job ${job.uid} with DentalMesh" }
            }
            delay(delayBetweenRequestsMillis)
        }
    }

    private suspend fun chargeCompleted(deadline: Instant) {
        for (job in workflowJobRepository.findPolling(POLLER_CHARGE)) {
            if (Instant.now() >= deadline) {
                logger.warn { "The lock expired before every completed job was charged, the rest waits" }
                return
            }
            try {
                workflowJobService.charge(job)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                logger.warn(exception) { "Could not charge job ${job.uid}" }
            }
        }
    }

    private suspend fun failTimedOut(deadline: Instant) {
        val now = Instant.now()
        for (job in workflowJobRepository.findPolling(POLLER_TIMEOUT)) {
            if (Instant.now() >= deadline) {
                logger.warn { "The lock expired before every timed out job was failed, the rest waits" }
                return
            }
            val error = timeoutError(job, now) ?: continue
            try {
                workflowJobService.fail(job, error)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                logger.warn(exception) { "Could not fail timed out job ${job.uid}" }
            }
        }
    }

    private fun timeoutError(job: WorkflowJob, now: Instant): String? = when (job.status) {
        JobStatus.CREATED -> "The job was not started within ${createdTimeout.toHours()} hours"
            .takeIf { now >= Instant.parse(job.createdAt) + createdTimeout }
        JobStatus.STARTED -> "The worker did not report a result"
            .takeIf { now >= Instant.parse(job.startedAt) + startedTimeout }
        else -> null
    }
}
