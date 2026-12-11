package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.mockk.coEvery
import io.smileinspector.workflowjobs.client.CmsApiClient
import io.smileinspector.workflowjobs.client.dto.CaseDto
import io.smileinspector.workflowjobs.dto.JobPageDto
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.mock.OTHER_ACCOUNT
import io.smileinspector.workflowjobs.mock.TEST_ACCOUNT_UID
import io.smileinspector.workflowjobs.mock.TEST_ROOT_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_TOKEN_WITHOUT_PERMISSION
import io.smileinspector.workflowjobs.mock.TEST_USER_UID
import io.smileinspector.workflowjobs.mock.resetToDefaults
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import java.util.UUID

private const val ADMIN_TOKEN = TEST_TOKEN_WITHOUT_PERMISSION

@MicronautTest(transactional = false, environments = [Environment.TEST])
class WorkflowJobsControllerTest(
    @param:Client("/") val client: HttpClient,
    private val workflowJobRepository: WorkflowJobRepository,
    private val cmsApiClient: CmsApiClient
) : StringSpec() {

    private suspend fun saveJob(
        accountUid: String = TEST_ACCOUNT_UID.toString(),
        userUid: String = TEST_USER_UID.toString(),
        type: JobType = JobType.SEGMENTATION,
        status: JobStatus = JobStatus.CREATED,
        caseCode: String = "CASE-1"
    ): WorkflowJob = workflowJobRepository.save(
        WorkflowJob.create(accountUid, userUid, type).apply {
            this.status = status
            this.caseCode = caseCode
        }
    )

    private fun findJobs(query: String, token: String = TEST_TOKEN): JobPageDto = client.toBlocking().retrieve(
        HttpRequest.GET<Any>("/v1/workflow-jobs?$query").bearerAuth(token),
        JobPageDto::class.java
    )

    private fun statusOf(block: () -> Any): HttpStatus = shouldThrow<HttpClientResponseException> { block() }.status

    init {
        "a user sees only their own jobs, newest first; an account admin sees the whole account" {
            val older = saveJob()
            val newer = saveJob()
            val colleagues = saveJob(userUid = UUID.randomUUID().toString())

            val mine = findJobs("limit=200").jobs.map { it.id }
            mine.take(2) shouldBe listOf(newer.uid, older.uid)
            mine shouldNotContain colleagues.uid

            findJobs("limit=200", ADMIN_TOKEN).jobs.map { it.id } shouldContain colleagues.uid
        }

        "names another user only as an account admin, and another account only as a root admin" {
            val colleague = UUID.randomUUID().toString()
            val colleagues = saveJob(userUid = colleague)
            val elsewhere = UUID.randomUUID().toString()
            val foreign = saveJob(accountUid = elsewhere)

            statusOf { findJobs("userId=$colleague") } shouldBe HttpStatus.FORBIDDEN
            statusOf { findJobs("accountId=$OTHER_ACCOUNT") } shouldBe HttpStatus.FORBIDDEN
            statusOf { findJobs("accountId=$OTHER_ACCOUNT", ADMIN_TOKEN) } shouldBe HttpStatus.FORBIDDEN

            findJobs("userId=$colleague", ADMIN_TOKEN).jobs.map { it.id } shouldBe listOf(colleagues.uid)
            findJobs("accountId=$elsewhere", TEST_ROOT_TOKEN).jobs.map { it.id } shouldBe listOf(foreign.uid)
        }

        "narrows to one case, still only the caller's own jobs unless they see the whole account" {
            val case = "CASE-${UUID.randomUUID()}"
            val mine = saveJob(caseCode = case)
            val colleagues = saveJob(userUid = UUID.randomUUID().toString(), caseCode = case)
            saveJob()

            findJobs("caseCode=$case").jobs.map { it.id } shouldBe listOf(mine.uid)
            findJobs("caseCode=$case", ADMIN_TOKEN).jobs.map { it.id } shouldBe listOf(colleagues.uid, mine.uid)
        }

        "gives a root admin the case's own account when they name a case and no account" {
            val elsewhere = UUID.randomUUID().toString()
            val case = "CASE-${UUID.randomUUID()}"
            val foreign = saveJob(accountUid = elsewhere, caseCode = case)
            coEvery { cmsApiClient.getCase(any(), case) } returns CaseDto(elsewhere)

            try {
                findJobs("caseCode=$case", TEST_ROOT_TOKEN).jobs.map { it.id } shouldBe listOf(foreign.uid)
            } finally {
                cmsApiClient.resetToDefaults()
            }
        }

        "pages with a cursor" {
            val account = UUID.randomUUID().toString()
            val first = saveJob(accountUid = account)
            val second = saveJob(accountUid = account, type = JobType.ARTICULATION, status = JobStatus.STARTED)
            val third = saveJob(accountUid = account)

            val page = findJobs("accountId=$account&limit=2", TEST_ROOT_TOKEN)
            page.jobs.map { it.id } shouldBe listOf(third.uid, second.uid)
            page.jobs[1].type shouldBe "articulation"
            page.jobs[1].userId shouldBe TEST_USER_UID.toString()
            val next = findJobs("accountId=$account&limit=2&cursor=${page.nextCursor}", TEST_ROOT_TOKEN)
            next.jobs.map { it.id } shouldBe listOf(first.uid)
            next.nextCursor shouldBe null

            statusOf { findJobs("limit=0") } shouldBe HttpStatus.BAD_REQUEST
            statusOf { findJobs("cursor=garbage") } shouldBe HttpStatus.BAD_REQUEST
        }

        "lists nothing without a token" {
            statusOf { client.toBlocking().retrieve(HttpRequest.GET<Any>("/v1/workflow-jobs")) } shouldBe
                HttpStatus.UNAUTHORIZED
        }
    }
}
