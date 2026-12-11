package io.smileinspector.workflowjobs.repository

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.exception.JobConcurrentlyModifiedException
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.JobType
import kotlinx.coroutines.flow.toList
import java.util.UUID

@MicronautTest(transactional = false, environments = [Environment.TEST])
class WorkflowJobRepositoryTest(private val repository: WorkflowJobRepository) : StringSpec() {

    private suspend fun newJob(
        accountUid: String = UUID.randomUUID().toString(),
        userUid: String = UUID.randomUUID().toString()
    ) = repository.save(WorkflowJob.create(accountUid, userUid, JobType.SEGMENTATION))

    init {
        "returns only the jobs of one user inside an account, newest first" {
            val accountUid = UUID.randomUUID().toString()
            val userUid = UUID.randomUUID().toString()

            val first = newJob(accountUid, userUid)
            val second = newJob(accountUid, userUid)
            val otherUser = newJob(accountUid, UUID.randomUUID().toString())

            val found = repository.findByAccount(accountUid, userUid, null, null).toList()

            found.map { it.uid } shouldBe listOf(second.uid, first.uid)
            found.map { it.uid }.contains(otherUser.uid) shouldBe false
        }

        "returns only the jobs older than the cursor, for an account and for a user" {
            val accountUid = UUID.randomUUID().toString()
            val userUid = UUID.randomUUID().toString()

            val first = newJob(accountUid, userUid)
            val second = newJob(accountUid, UUID.randomUUID().toString())
            val third = newJob(accountUid, userUid)

            repository.findByAccount(accountUid, null, null, third.uid).toList().map { it.uid } shouldBe
                listOf(second.uid, first.uid)
            repository.findByAccount(accountUid, userUid, null, third.uid).toList().map { it.uid } shouldBe
                listOf(first.uid)
        }

        "keeps the same user in two accounts apart" {
            val userUid = UUID.randomUUID().toString()
            val here = UUID.randomUUID().toString()
            val elsewhere = UUID.randomUUID().toString()

            val mine = newJob(here, userUid)
            newJob(elsewhere, userUid)

            repository.findByAccount(here, userUid, null, null).toList().map { it.uid } shouldBe
                listOf(mine.uid)
        }

        "derives the index key from the job rather than storing a copy" {
            val job = newJob()

            val reread = repository.findByAccountUidAndUid(job.accountUid, job.uid).shouldNotBeNull()
            reread.accountUserUid shouldBe "${job.accountUid}#${job.userUid}"
        }

        "assigns a version on the first write" {
            val job = newJob()

            repository.findByAccountUidAndUid(job.accountUid, job.uid).shouldNotBeNull().version shouldBe 1L
        }

        "increments the version on every accepted write" {
            val job = newJob()

            val reread = repository.findByAccountUidAndUid(job.accountUid, job.uid).shouldNotBeNull()
            reread.status = JobStatus.STARTED
            repository.save(reread)

            val after = repository.findByAccountUidAndUid(job.accountUid, job.uid).shouldNotBeNull()
            after.version shouldBe 2L
            after.status shouldBe JobStatus.STARTED
        }

        "rejects a write computed from a stale read instead of overwriting the winner" {
            val job = newJob()

            val first = repository.findByAccountUidAndUid(job.accountUid, job.uid).shouldNotBeNull()
            val second = repository.findByAccountUidAndUid(job.accountUid, job.uid).shouldNotBeNull()

            first.status = JobStatus.COMPLETED
            repository.save(first)

            second.status = JobStatus.FAILED
            shouldThrow<JobConcurrentlyModifiedException> { repository.save(second) }

            val after = repository.findByAccountUidAndUid(job.accountUid, job.uid).shouldNotBeNull()
            after.status shouldBe JobStatus.COMPLETED
            after.version shouldBe 2L
        }
    }
}
