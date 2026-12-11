package io.smileinspector.workflowjobs.service

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.exception.DentalMeshRateLimitedException
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import java.time.Duration
import java.time.Instant

class JobPollerTest : StringSpec({

    val jobs = List(20) { WorkflowJob.create("account", "user", JobType.CBCT_SEGMENTATION) }

    fun poller(
        service: CbctSegmentationJobService,
        interval: Duration,
        requestsPerSecond: Int,
        workflowJobService: WorkflowJobService = mockk(relaxed = true),
        timedOut: List<WorkflowJob> = emptyList()
    ) = JobPoller(
        mockk<WorkflowJobRepository> {
            coEvery { findPolling(POLLER_DENTALMESH) } returns jobs
            coEvery { findPolling(POLLER_CHARGE) } returns jobs.take(2)
            coEvery { findPolling(POLLER_TIMEOUT) } returns timedOut
        },
        mockk(),
        service,
        workflowJobService,
        interval,
        requestsPerSecond,
        Duration.ofHours(24),
        Duration.ofHours(1)
    )

    "paces its requests and stops when its lease does" {
        val synced = mutableListOf<String>()
        val service = mockk<CbctSegmentationJobService> {
            coEvery { sync(any(), any()) } answers { synced += firstArg<WorkflowJob>().uid }
        }

        poller(service, Duration.ofSeconds(2), requestsPerSecond = 4).syncAll()

        synced.size shouldBeInRange 3..5
    }

    "goes on past a job that fails, and stops at a 429" {
        var calls = 0
        val service = mockk<CbctSegmentationJobService> {
            coEvery { sync(any(), any()) } answers {
                calls++
                when (calls) {
                    1 -> throw IllegalStateException("one bad job")
                    3 -> throw DentalMeshRateLimitedException("DentalMesh answered 429")
                    else -> Unit
                }
            }
        }

        poller(service, Duration.ofMinutes(1), requestsPerSecond = 1000).syncAll()

        calls shouldBe 3
        coVerify(exactly = 3) { service.sync(any(), any()) }
    }

    "charges the completed jobs, going on past one that fails" {
        val workflowJobService = mockk<WorkflowJobService> {
            coEvery { charge(jobs[0]) } throws IllegalStateException("billing is down")
            coEvery { charge(jobs[1]) } returns Unit
        }
        val service = mockk<CbctSegmentationJobService> { coEvery { sync(any(), any()) } returns Unit }

        poller(service, Duration.ofMinutes(1), requestsPerSecond = 1000, workflowJobService).syncAll()

        coVerify(exactly = 1) { workflowJobService.charge(jobs[1]) }
    }

    "fails a job left Created or Started too long, and keeps the rest" {
        val now = Instant.now()
        fun job(status: JobStatus, createdAgo: Duration, startedAgo: Duration? = null) =
            WorkflowJob.create("account", "user", JobType.SEGMENTATION).apply {
                this.status = status
                createdAt = (now - createdAgo).toString()
                startedAt = startedAgo?.let { (now - it).toString() }
            }
        val abandoned = job(JobStatus.CREATED, Duration.ofHours(25))
        val waiting = job(JobStatus.CREATED, Duration.ofHours(23))
        val lost = job(JobStatus.STARTED, Duration.ofHours(30), Duration.ofMinutes(61))
        val running = job(JobStatus.STARTED, Duration.ofHours(30), Duration.ofMinutes(59))
        val workflowJobService = mockk<WorkflowJobService>(relaxed = true)
        val service = mockk<CbctSegmentationJobService> { coEvery { sync(any(), any()) } returns Unit }

        poller(
            service,
            Duration.ofMinutes(1),
            requestsPerSecond = 1000,
            workflowJobService,
            timedOut = listOf(abandoned, waiting, lost, running)
        ).syncAll()

        coVerify(exactly = 1) { workflowJobService.fail(abandoned, "The job was not started within 24 hours") }
        coVerify(exactly = 1) { workflowJobService.fail(lost, "The worker did not report a result") }
        coVerify(exactly = 0) { workflowJobService.fail(waiting, any()) }
        coVerify(exactly = 0) { workflowJobService.fail(running, any()) }
    }
})
