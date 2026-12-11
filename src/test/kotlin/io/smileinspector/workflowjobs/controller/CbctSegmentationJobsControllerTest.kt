package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.mockk.coEvery
import io.mockk.coVerify
import io.smileinspector.workflowjobs.auth.apikey.INTERNAL_API_KEY_HEADER
import io.smileinspector.workflowjobs.auth.permission.Permission
import io.smileinspector.workflowjobs.client.CmsApiClient
import io.smileinspector.workflowjobs.client.DentalMeshClient
import io.smileinspector.workflowjobs.client.dto.CaseDto
import io.smileinspector.workflowjobs.client.dto.CaseFilePathsDto
import io.smileinspector.workflowjobs.client.dto.MeteredActionRequestDto
import io.smileinspector.workflowjobs.client.dto.DentalMeshTaskDto
import io.smileinspector.workflowjobs.dto.JobCallbackDto
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.JobResponseDto
import io.smileinspector.workflowjobs.dto.OutputUrlsRequestDto
import io.smileinspector.workflowjobs.dto.OutputUrlsResponseDto
import io.smileinspector.workflowjobs.dto.cbct.CreateCbctSegmentationRequestDto
import io.smileinspector.workflowjobs.dto.cbct.StartCbctSegmentationRequestDto
import io.smileinspector.workflowjobs.exception.DentalMeshUnavailableException
import io.smileinspector.workflowjobs.mock.TEST_CBCT_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_CBCT_TOKEN_WITHOUT_CASES
import io.smileinspector.workflowjobs.mock.OTHER_ACCOUNT
import io.smileinspector.workflowjobs.mock.TEST_INTERNAL_API_KEY
import io.smileinspector.workflowjobs.mock.TEST_ROOT_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_SERVICE_BEARER
import io.smileinspector.workflowjobs.mock.caseFileUrl
import io.smileinspector.workflowjobs.mock.TEST_TOKEN
import io.smileinspector.workflowjobs.mock.resetToDefaults
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.META_COPY_ATTEMPTS
import io.smileinspector.workflowjobs.model.META_DENTALMESH_REQUEST
import io.smileinspector.workflowjobs.model.META_DENTALMESH_RESULTS
import io.smileinspector.workflowjobs.model.META_NOT_FOUND_SINCE
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import io.smileinspector.workflowjobs.service.CbctSegmentationJobService
import io.smileinspector.workflowjobs.service.JobPoller
import io.smileinspector.workflowjobs.service.LambdaInvoker
import io.smileinspector.workflowjobs.service.POLLER_CHARGE
import io.smileinspector.workflowjobs.service.POLLER_DENTALMESH
import io.smileinspector.workflowjobs.service.ServiceTokenIssuer
import io.smileinspector.workflowjobs.service.WorkflowJobService
import kotlinx.coroutines.coroutineScope

private const val COPIER = "dentalmesh-result-copier-test"
private const val CASE = "CASE-1"
private const val ARCHIVE = "cbct/ct_data.zip"
private const val STL_URL = "https://url.dentalmesh.ai/WxYz1234"
private const val REPORT_URL = "https://url.dentalmesh.ai/QrSt9012"
private val TASK_DONE = DentalMeshTaskDto(status = "success", stlUrl = STL_URL)

@MicronautTest(transactional = false, environments = [Environment.TEST])
class CbctSegmentationJobsControllerTest(
    @param:Client("/") val client: HttpClient,
    private val workflowJobRepository: WorkflowJobRepository,
    private val cbctSegmentationJobService: CbctSegmentationJobService,
    private val jobPoller: JobPoller,
    private val dentalMeshClient: DentalMeshClient,
    private val lambdaInvoker: LambdaInvoker,
    private val cmsApiClient: CmsApiClient,
    private val serviceTokenIssuer: ServiceTokenIssuer,
    private val workflowJobService: WorkflowJobService
) : StringSpec() {

    private fun request(vararg paths: String = arrayOf(ARCHIVE), caseCode: String = CASE) =
        CreateCbctSegmentationRequestDto(
            caseCode = caseCode,
            files = paths.map { CreateCbctSegmentationRequestDto.FileDto(path = it) }
        )

    private fun createJob(body: CreateCbctSegmentationRequestDto = request(), token: String = TEST_CBCT_TOKEN) =
        client.toBlocking().exchange(
            HttpRequest.POST("/v1/cbct-segmentation", body).bearerAuth(token),
            JobCreatedResponseDto::class.java
        )

    private fun startJob(
        jobId: String,
        body: StartCbctSegmentationRequestDto = StartCbctSegmentationRequestDto(),
        token: String = TEST_CBCT_TOKEN
    ) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/cbct-segmentation/$jobId/start", body).bearerAuth(token),
        String::class.java
    )

    private fun readJob(jobId: String, token: String = TEST_CBCT_TOKEN) = client.toBlocking().exchange(
        HttpRequest.GET<Any>("/v1/cbct-segmentation/$jobId").bearerAuth(token),
        JobResponseDto::class.java
    ).body()

    private var cases = 0

    private fun startedJob(): String = createJob(request(caseCode = "CASE-${++cases}")).body().id.also { startJob(it) }

    private suspend fun caseOf(jobId: String) = stored(jobId).caseCode.shouldNotBeNull()

    private suspend fun stored(jobId: String) = workflowJobRepository.findOneByUid(jobId).shouldNotBeNull()

    private suspend fun sync(jobId: String) = coroutineScope { cbctSegmentationJobService.sync(stored(jobId), this) }

    private suspend fun charge(jobId: String) = workflowJobService.charge(stored(jobId))

    private suspend fun <T> withTaskStatus(task: DentalMeshTaskDto?, block: suspend () -> T): T {
        coEvery { dentalMeshClient.status(any()) } returns task
        return try {
            block()
        } finally {
            dentalMeshClient.resetToDefaults()
        }
    }

    private fun reserveOutput(jobId: String) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/cbct-segmentation/$jobId/output/presigned-urls", OutputUrlsRequestDto(listOf("stl.zip")))
            .header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
        OutputUrlsResponseDto::class.java
    )

    private fun callBack(jobId: String, status: String) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/cbct-segmentation/$jobId/callback", JobCallbackDto(status))
            .header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
        Unit::class.java
    )

    private suspend fun completedJob(): String {
        val jobId = startedJob()
        withTaskStatus(TASK_DONE) { sync(jobId) }
        reserveOutput(jobId)
        callBack(jobId, "Completed")
        return jobId
    }

    private suspend fun chargedFor(jobId: String) {
        val case = caseOf(jobId)
        coVerify(exactly = 1) {
            cmsApiClient.performMeteredAction(
                TEST_SERVICE_BEARER,
                case,
                MeteredActionRequestDto("AI_CBCT_SEGMENTATION", "AI_CBCT_SEGMENTATION:$jobId")
            )
        }
    }

    private suspend fun notChargedFor(jobId: String) {
        val case = caseOf(jobId)
        coVerify(exactly = 0) { cmsApiClient.performMeteredAction(any(), case, any()) }
    }

    private fun lastCopierPayload(): String {
        val dispatched = mutableListOf<String>()
        coVerify { lambdaInvoker.invokeAsync(COPIER, capture(dispatched)) }
        return dispatched.last()
    }

    init {
        "registers a job for an archive in a case, with nothing to upload" {
            val response = createJob()

            response.status() shouldBe HttpStatus.CREATED
            coVerify { cmsApiClient.downloadUrls("Bearer $TEST_CBCT_TOKEN", CASE, CaseFilePathsDto(listOf(ARCHIVE)), false) }
            val job = stored(response.body().id)
            job.caseCode shouldBe CASE
            readJob(job.uid).input.map { it.name to it.downloadUrl } shouldContainExactly listOf(ARCHIVE to null)
            coVerify(exactly = 0) { cmsApiClient.getCase("Bearer $TEST_CBCT_TOKEN", any()) }
        }

        "runs a root admin's job for the case's own account, with what that account needs on the case" {
            coEvery { cmsApiClient.getCase("Bearer $TEST_ROOT_TOKEN", "ROOT-CASE") } returns CaseDto(OTHER_ACCOUNT)
            try {
                val created = createJob(request(caseCode = "ROOT-CASE"), TEST_ROOT_TOKEN).body()

                val job = stored(created.id)
                job.accountUid shouldBe OTHER_ACCOUNT
                startJob(created.id, token = TEST_ROOT_TOKEN).status() shouldBe HttpStatus.OK
                readJob(created.id, TEST_ROOT_TOKEN).status shouldBe JobStatus.STARTED.value
                shouldThrow<HttpClientResponseException> { readJob(created.id) }.status shouldBe HttpStatus.NOT_FOUND
            } finally {
                cmsApiClient.resetToDefaults()
            }
        }

        "refuses a root admin's job on a case CMS does not know" {
            coEvery { cmsApiClient.getCase(any(), any()) } returns null
            try {
                shouldThrow<HttpClientResponseException> { createJob(token = TEST_ROOT_TOKEN) }
                    .status shouldBe HttpStatus.BAD_REQUEST
            } finally {
                cmsApiClient.resetToDefaults()
            }
        }

        "refuses a user who cannot both read and write cases" {
            shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/cbct-segmentation", request()).bearerAuth(TEST_CBCT_TOKEN_WITHOUT_CASES),
                    JobCreatedResponseDto::class.java
                )
            }.status shouldBe HttpStatus.FORBIDDEN
        }

        "refuses anything but one zip or rar archive at a safe path of a named case" {
            listOf(
                request(*emptyArray()),
                request("a.zip", "b.zip"),
                request("scan.dcm"),
                request("/cbct/a.zip"),
                request("cbct/../a.zip"),
                request(caseCode = ""),
                request(caseCode = "a/b")
            ).forEach { body ->
                shouldThrow<HttpClientResponseException> { createJob(body) }.status shouldBe HttpStatus.BAD_REQUEST
            }

            createJob(request("CT_DATA.RAR")).status() shouldBe HttpStatus.CREATED
        }

        "hands out an upload URL into the job's input folder for an archive named for upload" {
            val body = CreateCbctSegmentationRequestDto(
                caseCode = "CASE-UPLOAD",
                files = listOf(CreateCbctSegmentationRequestDto.FileDto(name = "ct_data.zip"))
            )
            val created = createJob(body).body()

            val path = "cbct-segmentation/${created.id}/input/ct_data.zip"
            created.files.map { it.name to it.uploadUrl } shouldBe listOf("ct_data.zip" to caseFileUrl(path))
            readJob(created.id).input.map { it.name } shouldBe listOf(path)

            startJob(created.id).status() shouldBe HttpStatus.OK
            withTaskStatus(null) { sync(created.id) }
            coVerify { dentalMeshClient.submit(created.id, caseFileUrl(path), any()) }
        }

        "answers a repeated create with the case's job for the same referenceId and archive" {
            val body = request(caseCode = "CASE-REF").copy(referenceId = "scan-1")
            val first = createJob(body).body()
            first.status shouldBe JobStatus.CREATED.value

            createJob(body).body() shouldBe first
            startJob(first.id)
            createJob(body).body() shouldBe first.copy(status = JobStatus.STARTED.value)
        }

        "creates a new job once the case's job for the same referenceId failed" {
            val body = request(caseCode = "CASE-REF-FAILED").copy(referenceId = "scan-1")
            val first = createJob(body).body()
            workflowJobService.fail(stored(first.id), "Segmentation aborted")

            val second = createJob(body).body()
            second.id shouldNotBe first.id
            stored(second.id).referenceId shouldBe "scan-1"
        }

        "matches neither another archive nor a create without a referenceId" {
            val body = request(caseCode = "CASE-REF-OTHER").copy(referenceId = "scan-1")
            val first = createJob(body).body()

            createJob(request("cbct/other.zip", caseCode = "CASE-REF-OTHER").copy(referenceId = "scan-1"))
                .body().id shouldNotBe first.id
            createJob(request(caseCode = "CASE-REF-OTHER")).body().id shouldNotBe first.id
        }

        "submits on the first poll, ordering STL models alone unless told otherwise" {
            val created = createJob().body()

            startJob(created.id).status() shouldBe HttpStatus.OK
            coVerify(exactly = 0) { dentalMeshClient.submit(created.id, any(), any()) }
            withTaskStatus(null) { sync(created.id) }

            coVerify {
                serviceTokenIssuer.bearerFor(
                    match { it.uid == created.id },
                    listOf(
                        Permission.CMS_CASES_READ,
                        Permission.CMS_CASES_WRITE,
                        Permission.ALLOW_AI_CBCT_SEGMENTATION
                    )
                )
                cmsApiClient.downloadUrls(TEST_SERVICE_BEARER, CASE, CaseFilePathsDto(listOf(ARCHIVE)), true)
                dentalMeshClient.submit(created.id, caseFileUrl(ARCHIVE), mapOf("order_type" to "stl_access"))
            }
            stored(created.id).meta[META_DENTALMESH_REQUEST] shouldBe """{"order_type":"stl_access"}"""
        }

        "lays the caller's parameters over the defaults and stores them" {
            val created = createJob().body()
            val parameters = mapOf("order_type" to "stl_ref_combo", "metadata" to mapOf("no_airway" to true))

            startJob(created.id, StartCbctSegmentationRequestDto(parameters)).status() shouldBe HttpStatus.OK
            withTaskStatus(null) { sync(created.id) }

            coVerify { dentalMeshClient.submit(created.id, any(), parameters) }
            val job = stored(created.id)
            job.status shouldBe JobStatus.STARTED
            job.pollerName shouldBe POLLER_DENTALMESH
            job.meta[META_DENTALMESH_REQUEST] shouldBe """{"order_type":"stl_ref_combo","metadata":{"no_airway":true}}"""
            workflowJobRepository.findPolling(POLLER_DENTALMESH).map { it.uid } shouldContain created.id
        }

        "refuses a caller who names the task or the archive" {
            val created = createJob().body()

            listOf("guid", "url").forEach { field ->
                shouldThrow<HttpClientResponseException> {
                    startJob(created.id, StartCbctSegmentationRequestDto(mapOf(field to "mine")))
                }.status shouldBe HttpStatus.BAD_REQUEST
            }

            stored(created.id).status shouldBe JobStatus.CREATED
        }

        "refuses a job whose case or archive cannot be read" {
            listOf(
                { coEvery { cmsApiClient.downloadUrls(any(), any(), any(), any()) } returns emptyList() },
                { coEvery { cmsApiClient.downloadUrls(any(), any(), any(), any()) } returns null },
                {
                    coEvery { cmsApiClient.downloadUrls(any(), any(), any(), any()) } throws
                        HttpClientResponseException("Forbidden", HttpResponse.status<Any>(HttpStatus.FORBIDDEN))
                }
            ).forEach { breakCase ->
                breakCase()
                try {
                    shouldThrow<HttpClientResponseException> { createJob() }.status shouldBe HttpStatus.BAD_REQUEST
                } finally {
                    cmsApiClient.resetToDefaults()
                }
            }
        }

        "takes a task DentalMesh already holds as submitted" {
            val jobId = startedJob()
            coEvery { dentalMeshClient.submit(any(), any(), any()) } returns false
            coEvery { dentalMeshClient.status(any()) } returnsMany listOf(null, DentalMeshTaskDto(status = "pending"))

            try {
                sync(jobId)
            } finally {
                dentalMeshClient.resetToDefaults()
            }

            stored(jobId).status shouldBe JobStatus.STARTED
        }

        "fails the job DentalMesh refuses on the first poll" {
            val created = createJob().body()
            startJob(created.id).status() shouldBe HttpStatus.OK
            coEvery { dentalMeshClient.submit(any(), any(), any()) } throws
                IllegalArgumentException("parameters refused: order_type: bad")
            try {
                withTaskStatus(null) { sync(created.id) }
            } finally {
                dentalMeshClient.resetToDefaults()
            }

            val job = readJob(created.id)
            job.status shouldBe JobStatus.FAILED.value
            job.error shouldBe "parameters refused: order_type: bad"
            stored(created.id).pollerName shouldBe null
        }

        "sends a submit that did not get through again on a later poll" {
            listOf(
                { coEvery { dentalMeshClient.submit(any(), any(), any()) } throws DentalMeshUnavailableException("500") },
                {
                    coEvery { dentalMeshClient.submit(any(), any(), any()) } returns false
                    coEvery { dentalMeshClient.status(any()) } returns null
                }
            ).forEach { breakSubmit ->
                val jobId = startedJob()
                breakSubmit()
                try {
                    withTaskStatus(null) { sync(jobId) }
                } finally {
                    dentalMeshClient.resetToDefaults()
                }
                stored(jobId).status shouldBe JobStatus.STARTED
                // The grace period is 0s here, so without this the second poll would fail the job.
                workflowJobRepository.save(stored(jobId).apply { meta.remove(META_NOT_FOUND_SINCE) })

                withTaskStatus(null) { sync(jobId) }

                coVerify(exactly = 2) {
                    dentalMeshClient.submit(jobId, caseFileUrl(ARCHIVE), mapOf("order_type" to "stl_access"))
                }
                stored(jobId).status shouldBe JobStatus.STARTED
            }
        }

        "fails at once a job whose archive is gone when the poller sends it again" {
            val jobId = startedJob()
            coEvery { cmsApiClient.downloadUrls(any(), any(), any(), any()) } returns emptyList()
            try {
                withTaskStatus(null) { sync(jobId) }
            } finally {
                cmsApiClient.resetToDefaults()
            }

            val job = readJob(jobId)
            job.status shouldBe JobStatus.FAILED.value
            job.error shouldBe "File on path $ARCHIVE not found for case ${caseOf(jobId)}"
        }

        "leaves a job in progress, or in a status it does not know, as it is" {
            listOf("pending", "running", "uploading", "something_new").forEach { status ->
                val jobId = startedJob()

                withTaskStatus(DentalMeshTaskDto(status = status)) { sync(jobId) }

                readJob(jobId).status shouldBe "Started"
                stored(jobId).pollerName shouldBe POLLER_DENTALMESH
                coVerify(exactly = 0) { lambdaInvoker.invokeAsync(COPIER, match { it.contains(jobId) }) }
            }
        }

        "copies the result into the case and completes once the copier calls back" {
            val jobId = startedJob()

            withTaskStatus(DentalMeshTaskDto(status = "success", stlUrl = STL_URL, reportUrl = REPORT_URL)) { sync(jobId) }

            val payload = lastCopierPayload()
            payload shouldContain """"job_uid":"$jobId""""
            payload shouldContain """"files":[{"name":"stl","download_url":"$STL_URL"},""" +
                """{"name":"report","download_url":"$REPORT_URL"}]"""
            payload shouldContain "/v1/cbct-segmentation/$jobId/callback"
            payload shouldContain "/v1/cbct-segmentation/$jobId/output/presigned-urls"
            stored(jobId).meta[META_DENTALMESH_RESULTS] shouldBe """{"stl":"$STL_URL","report":"$REPORT_URL"}"""
            readJob(jobId).status shouldBe "Started"

            val folder = "cbct-segmentation/$jobId/result"
            val slots = client.toBlocking().exchange(
                HttpRequest.POST("/v1/cbct-segmentation/$jobId/output/presigned-urls", OutputUrlsRequestDto(listOf("stl.zip", "report.pdf")))
                    .header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
                OutputUrlsResponseDto::class.java
            )
            slots.status() shouldBe HttpStatus.CREATED
            slots.body().files.map { it.name to it.uploadUrl } shouldContainExactly listOf(
                "stl.zip" to caseFileUrl("$folder/stl.zip"),
                "report.pdf" to caseFileUrl("$folder/report.pdf")
            )
            val jobCase = caseOf(jobId)
            coVerify(exactly = 0) {
                cmsApiClient.completeUploads(any(), jobCase, match { "uid-request.json" !in it.uids })
            }

            client.toBlocking().exchange(
                HttpRequest.POST("/v1/cbct-segmentation/$jobId/callback", JobCallbackDto("Completed"))
                    .header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
                Unit::class.java
            )

            val case = caseOf(jobId)
            coVerify {
                cmsApiClient.completeUploads(
                    TEST_SERVICE_BEARER,
                    case,
                    match { it.uids.toSet() == setOf("uid-stl.zip", "uid-report.pdf") }
                )
            }
            val job = readJob(jobId)
            job.status shouldBe "Completed"
            job.input.map { it.name } shouldContainExactly listOf(ARCHIVE)
            job.output.map { it.id to it.name } shouldContainExactlyInAnyOrder listOf(
                "uid-stl.zip" to "$folder/stl.zip",
                "uid-report.pdf" to "$folder/report.pdf"
            )
            job.input.single().downloadUrl shouldBe caseFileUrl(ARCHIVE)
            job.output.forEach { it.downloadUrl shouldBe caseFileUrl(it.name) }
        }

        "charges a completed job on the next poll, and only then stops polling it" {
            val jobId = completedJob()

            readJob(jobId).status shouldBe "Completed"
            stored(jobId).pollerName shouldBe POLLER_CHARGE
            workflowJobRepository.findPolling(POLLER_DENTALMESH).map { it.uid } shouldNotContain jobId
            notChargedFor(jobId)

            charge(jobId)

            chargedFor(jobId)
            stored(jobId).pollerName shouldBe null
            workflowJobRepository.findPolling(POLLER_CHARGE).map { it.uid } shouldNotContain jobId
        }

        "keeps a completed job polled while billing is unavailable" {
            val jobId = completedJob()
            coEvery { cmsApiClient.performMeteredAction(any(), any(), any()) } throws
                HttpClientResponseException("Service Unavailable", HttpResponse.status<Any>(HttpStatus.SERVICE_UNAVAILABLE))
            try {
                shouldThrow<HttpClientResponseException> { charge(jobId) }
            } finally {
                cmsApiClient.resetToDefaults()
            }
            stored(jobId).pollerName shouldBe POLLER_CHARGE

            charge(jobId)

            stored(jobId).pollerName shouldBe null
        }

        "keeps a completed job polled while CMS answers 404 to the charge" {
            val jobId = completedJob()
            coEvery { cmsApiClient.performMeteredAction(any(), any(), any()) } returns
                HttpResponse.status(HttpStatus.NOT_FOUND)
            try {
                shouldThrow<IllegalStateException> { charge(jobId) }
            } finally {
                cmsApiClient.resetToDefaults()
            }

            stored(jobId).pollerName shouldBe POLLER_CHARGE
        }

        "stops polling a completed job billing refuses to charge" {
            val jobId = completedJob()
            coEvery { cmsApiClient.performMeteredAction(any(), any(), any()) } throws
                HttpClientResponseException("Bad Gateway", HttpResponse.status<Any>(HttpStatus.BAD_GATEWAY))
            try {
                charge(jobId)
            } finally {
                cmsApiClient.resetToDefaults()
            }

            stored(jobId).pollerName shouldBe null
        }

        "charges nothing for a failed job" {
            val jobId = startedJob()

            withTaskStatus(DentalMeshTaskDto(status = "error")) { sync(jobId) }

            readJob(jobId).status shouldBe "Failed"
            stored(jobId).pollerName shouldBe null
            notChargedFor(jobId)
        }

        "sends the copier again while it stays silent, then gives up" {
            val jobId = startedJob()
            withTaskStatus(TASK_DONE) { sync(jobId) }

            sync(jobId)
            stored(jobId).meta[META_COPY_ATTEMPTS] shouldBe "2"
            lastCopierPayload() shouldContain """"files":[{"name":"stl","download_url":"$STL_URL"}]"""

            sync(jobId)
            val job = readJob(jobId)
            job.status shouldBe "Failed"
            job.error shouldBe "Result copy did not finish after 2 attempts"
        }

        "fails the job with the reason DentalMesh gives" {
            val jobId = startedJob()

            withTaskStatus(DentalMeshTaskDto(status = "error", errorDescription = "PROCESSING_ERROR")) {
                sync(jobId)
            }

            val job = readJob(jobId)
            job.status shouldBe "Failed"
            job.error shouldBe "PROCESSING_ERROR"
            stored(jobId).pollerName shouldBe null
        }

        "fails the job on every terminal DentalMesh status but success" {
            listOf("error_uploading", "aborted").forEach { status ->
                val jobId = startedJob()

                withTaskStatus(DentalMeshTaskDto(status = status)) { sync(jobId) }

                val job = readJob(jobId)
                job.status shouldBe "Failed"
                job.error shouldBe "Segmentation $status"
            }
        }

        "fails a success that carries no result link" {
            val jobId = startedJob()

            withTaskStatus(DentalMeshTaskDto(status = "success")) { sync(jobId) }

            readJob(jobId).error shouldBe "Segmentation finished without a result"
        }

        "forgets a missing task once DentalMesh finds it" {
            val jobId = startedJob()

            withTaskStatus(null) { sync(jobId) }
            sync(jobId)

            readJob(jobId).status shouldBe "Started"
            stored(jobId).meta[META_NOT_FOUND_SINCE] shouldBe null

            withTaskStatus(null) { sync(jobId) }
            readJob(jobId).status shouldBe "Started"
        }

        "fails a job DentalMesh does not know" {
            val jobId = startedJob()

            withTaskStatus(null) {
                sync(jobId)
                readJob(jobId).status shouldBe "Started"
                stored(jobId).meta[META_NOT_FOUND_SINCE].shouldNotBeNull()

                sync(jobId)
            }

            readJob(jobId).status shouldBe "Failed"
            readJob(jobId).error shouldBe "Segmentation could not be started, try again with a new job"
        }

        "keeps the internal endpoints behind the shared key" {
            val jobId = startedJob()

            shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/cbct-segmentation/$jobId/callback", JobCallbackDto("Completed")),
                    Unit::class.java
                )
            }.status shouldBe HttpStatus.UNAUTHORIZED

            readJob(jobId).status shouldBe "Started"
        }

        "takes its own permission, not the segmentation one" {
            shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/cbct-segmentation", request()).bearerAuth(TEST_TOKEN),
                    JobCreatedResponseDto::class.java
                )
            }.status shouldBe HttpStatus.FORBIDDEN

            val jobId = createJob().body().id
            shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.GET<Any>("/v1/segmentation/$jobId").bearerAuth(TEST_TOKEN),
                    JobResponseDto::class.java
                )
            }.status shouldBe HttpStatus.NOT_FOUND
        }

        // Runs last: it syncs every CBCT job the tests above left.
        "polls from one instance per interval" {
            val first = startedJob()
            withTaskStatus(TASK_DONE) { jobPoller.poll() }
            stored(first).meta[META_DENTALMESH_RESULTS].shouldNotBeNull()

            val second = startedJob()
            withTaskStatus(TASK_DONE) { jobPoller.poll() }
            stored(second).meta[META_DENTALMESH_RESULTS] shouldBe null
        }
    }
}
