package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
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
import io.smileinspector.workflowjobs.client.dto.CaseDto
import io.smileinspector.workflowjobs.client.dto.CaseFilePathsDto
import io.smileinspector.workflowjobs.client.dto.MeteredActionRequestDto
import io.smileinspector.workflowjobs.dto.JobCallbackDto
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.JobResponseDto
import io.smileinspector.workflowjobs.dto.OutputUrlsRequestDto
import io.smileinspector.workflowjobs.dto.OutputUrlsResponseDto
import io.smileinspector.workflowjobs.dto.articulation.CreateArticulationRequestDto
import io.smileinspector.workflowjobs.dto.articulation.ROLE_LOWER
import io.smileinspector.workflowjobs.dto.articulation.ROLE_UPPER
import io.smileinspector.workflowjobs.dto.articulation.StartArticulationRequestDto
import io.smileinspector.workflowjobs.mock.OTHER_ACCOUNT
import io.smileinspector.workflowjobs.mock.TEST_ARTICULATION_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_INTERNAL_API_KEY
import io.smileinspector.workflowjobs.mock.TEST_ROOT_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_SERVICE_BEARER
import io.smileinspector.workflowjobs.mock.TEST_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_TOKEN_WITHOUT_PERMISSION
import io.smileinspector.workflowjobs.mock.caseFileUrl
import io.smileinspector.workflowjobs.mock.resetToDefaults
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.META_ARTICULATION_MODEL_ID
import io.smileinspector.workflowjobs.model.META_OCCLUSAL_MODEL_ID
import io.smileinspector.workflowjobs.model.META_TOKEN_PERMISSIONS
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import io.smileinspector.workflowjobs.service.LambdaInvoker
import io.smileinspector.workflowjobs.service.POLLER_CHARGE
import io.smileinspector.workflowjobs.service.WorkflowJobService

private const val CASE = "ART-CASE"
private val BOTH_JAWS = listOf(ROLE_UPPER to "scans/upper.ctm", ROLE_LOWER to "scans/lower.ctm")
private val OUTPUTS = listOf("output.json", "pair.png", "upper.ply", "upper.bin", "lower.ply", "lower.bin")

@MicronautTest(transactional = false, environments = [Environment.TEST])
class ArticulationJobsControllerTest(
    @param:Client("/") val client: HttpClient,
    private val workflowJobRepository: WorkflowJobRepository,
    private val lambdaInvoker: LambdaInvoker,
    private val cmsApiClient: CmsApiClient,
    private val workflowJobService: WorkflowJobService
) : StringSpec() {

    private fun request(
        files: List<Pair<String, String>> = BOTH_JAWS,
        caseCode: String = CASE,
        referenceId: String? = null,
        occlusalDirectionUpper: List<Double>? = null,
        occlusalDirectionLower: List<Double>? = null
    ) = CreateArticulationRequestDto(
        caseCode = caseCode,
        files = files.map { (role, path) ->
            CreateArticulationRequestDto.FileDto(
                path = path,
                role = role,
                occlusalDirection = if (role == ROLE_UPPER) occlusalDirectionUpper else occlusalDirectionLower
            )
        },
        referenceId = referenceId
    )

    private fun createJob(body: CreateArticulationRequestDto = request(), token: String = TEST_ARTICULATION_TOKEN) =
        client.toBlocking().exchange(
            HttpRequest.POST("/v1/articulation", body).bearerAuth(token),
            JobCreatedResponseDto::class.java
        )

    private fun startJob(
        jobId: String,
        request: StartArticulationRequestDto = StartArticulationRequestDto(),
        token: String = TEST_ARTICULATION_TOKEN
    ) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/articulation/$jobId/start", request).bearerAuth(token),
        String::class.java
    )

    private fun readJob(jobId: String, token: String = TEST_ARTICULATION_TOKEN) = client.toBlocking().exchange(
        HttpRequest.GET<Any>("/v1/articulation/$jobId").bearerAuth(token),
        JobResponseDto::class.java
    )

    private fun outputUrls(
        jobId: String,
        filePaths: List<String> = OUTPUTS,
        apiKey: String? = TEST_INTERNAL_API_KEY
    ) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/articulation/$jobId/output/presigned-urls", OutputUrlsRequestDto(filePaths))
            .let { if (apiKey == null) it else it.header(INTERNAL_API_KEY_HEADER, apiKey) },
        OutputUrlsResponseDto::class.java
    )

    private fun callback(jobId: String, status: String = "Completed") = client.toBlocking().exchange(
        HttpRequest.POST("/v1/articulation/$jobId/callback", JobCallbackDto(status))
            .header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
        Unit::class.java
    )

    private fun lastWorkerPayload(): String {
        val dispatched = mutableListOf<String>()
        coVerify { lambdaInvoker.invokeAsync(any(), capture(dispatched)) }
        return dispatched.last()
    }

    init {
        "registers a job on two scans already in a case, checked with the caller's own token" {
            val response = createJob(request(caseCode = "ART-NEW"))

            response.status() shouldBe HttpStatus.CREATED
            coVerify {
                cmsApiClient.downloadUrls(
                    "Bearer $TEST_ARTICULATION_TOKEN",
                    "ART-NEW",
                    CaseFilePathsDto(listOf("scans/upper.ctm", "scans/lower.ctm")),
                    false
                )
            }
            readJob(response.body().id).body().input.map { it.name } shouldContainExactly
                listOf("scans/upper.ctm", "scans/lower.ctm")
        }

        "runs a root admin's job for the case's own account, with what that account needs on the case" {
            coEvery { cmsApiClient.getCase("Bearer $TEST_ROOT_TOKEN", "ROOT-CASE") } returns CaseDto(OTHER_ACCOUNT)
            try {
                val created = createJob(request(caseCode = "ROOT-CASE"), TEST_ROOT_TOKEN).body()

                val job = workflowJobRepository.findOneByUid(created.id).shouldNotBeNull()
                job.accountUid shouldBe OTHER_ACCOUNT
                job.meta[META_TOKEN_PERMISSIONS] shouldBe listOf(
                    Permission.CMS_CASES_READ,
                    Permission.CMS_CASES_WRITE,
                    Permission.VIEW_ALL_ACCOUNT_CASES,
                    Permission.ALLOW_AI_ARTICULATION,
                    Permission.ROOT_ADMIN
                ).joinToString(",")
                startJob(created.id, token = TEST_ROOT_TOKEN).status() shouldBe HttpStatus.OK
                readJob(created.id, TEST_ROOT_TOKEN).body().status shouldBe JobStatus.STARTED.value
                shouldThrow<HttpClientResponseException> { readJob(created.id) }.status shouldBe HttpStatus.NOT_FOUND
            } finally {
                cmsApiClient.resetToDefaults()
            }
        }

        "refuses anything but one upper and one lower" {
            listOf(
                listOf(ROLE_UPPER to "upper.ctm"),
                BOTH_JAWS + (ROLE_UPPER to "extra.ctm"),
                listOf(ROLE_UPPER to "a.ctm", ROLE_UPPER to "b.ctm"),
                listOf("sideways" to "a.ctm", ROLE_LOWER to "b.ctm")
            ).forEach { files ->
                shouldThrow<HttpClientResponseException> { createJob(request(files)) }
                    .status shouldBe HttpStatus.BAD_REQUEST
            }
        }

        "refuses two scans under one path, and a path that escapes the case" {
            shouldThrow<HttpClientResponseException> {
                createJob(request(listOf(ROLE_UPPER to "scan.ctm", ROLE_LOWER to "scan.ctm")))
            }.status shouldBe HttpStatus.BAD_REQUEST

            shouldThrow<HttpClientResponseException> {
                createJob(request(listOf(ROLE_UPPER to "../../etc/passwd", ROLE_LOWER to "lower.ctm")))
            }.status shouldBe HttpStatus.BAD_REQUEST
        }

        "refuses an occlusal direction that is not three numbers" {
            shouldThrow<HttpClientResponseException> { createJob(request(occlusalDirectionUpper = listOf(0.0, 1.0))) }
                .status shouldBe HttpStatus.BAD_REQUEST
        }

        "tells the worker which scan is which jaw, and that this is an articulation" {
            val created = createJob(request(occlusalDirectionUpper = listOf(0.0, 0.0, -1.0))).body()

            startJob(created.id).status() shouldBe HttpStatus.OK

            val payload = lastWorkerPayload()
            payload shouldContain """"job_type":"articulation""""
            payload shouldContain """"role":"upper""""
            payload shouldContain """"role":"lower""""
            payload shouldContain """"occlusal_direction":[0.0,0.0,-1.0]"""
            payload shouldContain """"download_url":"${caseFileUrl("scans/upper.ctm")}""""
            payload shouldContain """"download_url":"${caseFileUrl("scans/lower.ctm")}""""
            payload shouldNotContain "input_files_download_urls"
        }

        "runs without the articulation network while the registry declares no default for it" {
            val created = createJob().body()

            startJob(created.id)

            val job = workflowJobRepository.findOneByUid(created.id).shouldNotBeNull()
            job.meta[META_OCCLUSAL_MODEL_ID] shouldBe "stage1_occlusal_model_v2"
            job.meta[META_ARTICULATION_MODEL_ID] shouldBe null
            val payload = lastWorkerPayload()
            payload shouldNotContain "articulation_model_v1"
            payload shouldNotContain """"articulation":{"""
        }

        "records the articulation model a caller named, and keeps what create recorded" {
            val created = createJob(request(occlusalDirectionLower = listOf(0.0, 0.0, 1.0))).body()

            startJob(created.id, StartArticulationRequestDto(articulationModelId = "articulation_model_v1"))

            val job = workflowJobRepository.findOneByUid(created.id).shouldNotBeNull()
            job.meta[META_ARTICULATION_MODEL_ID] shouldBe "articulation_model_v1"
            lastWorkerPayload() shouldContain """"occlusal_direction":[0.0,0.0,1.0]"""
        }

        "hands the caller's metadata to the worker as it arrived" {
            val created = createJob().body()

            startJob(
                created.id,
                StartArticulationRequestDto(metadata = mapOf("postprocess" to false, "settle" to mapOf("steps" to 3)))
            ).status() shouldBe HttpStatus.OK

            val payload = lastWorkerPayload()
            payload shouldContain """"metadata":{"""
            payload shouldContain """"postprocess":false"""
            payload shouldContain """"settle":{"steps":3}"""
        }

        "leaves metadata off the worker's payload when the caller sent none" {
            val created = createJob().body()

            startJob(created.id).status() shouldBe HttpStatus.OK

            lastWorkerPayload() shouldNotContain "metadata"
        }

        "puts the job back to Created when geom cannot be invoked" {
            val created = createJob(request(occlusalDirectionUpper = listOf(0.0, 0.0, -1.0))).body()

            coEvery { lambdaInvoker.invokeAsync(any(), any()) } throws RuntimeException("geom is down")
            try {
                shouldThrow<HttpClientResponseException> { startJob(created.id) }
                    .status shouldBe HttpStatus.INTERNAL_SERVER_ERROR
            } finally {
                coEvery { lambdaInvoker.invokeAsync(any(), any()) } returns Unit
            }

            val job = workflowJobRepository.findOneByUid(created.id).shouldNotBeNull()
            job.status shouldBe JobStatus.CREATED
            job.startedAt shouldBe null
            job.meta[META_OCCLUSAL_MODEL_ID] shouldBe null

            startJob(created.id).status() shouldBe HttpStatus.OK
            lastWorkerPayload() shouldContain """"occlusal_direction":[0.0,0.0,-1.0]"""
        }

        "refuses an unknown articulation model" {
            val created = createJob().body()

            shouldThrow<HttpClientResponseException> {
                startJob(created.id, StartArticulationRequestDto(articulationModelId = "nope"))
            }.status shouldBe HttpStatus.BAD_REQUEST

            readJob(created.id).body().status shouldBe "Created"
        }

        "answers the read with the transform once the worker has called back" {
            val created = createJob(request(caseCode = "ART-DONE")).body()
            val folder = "articulation/${created.id}/result"
            startJob(created.id)

            outputUrls(created.id).body().files.map { it.uploadUrl } shouldContainExactly
                OUTPUTS.map { caseFileUrl("$folder/$it") }
            callback(created.id)

            val job = readJob(created.id).body()
            job.status shouldBe "Completed"
            job.output.map { it.name to it.downloadUrl } shouldContainExactlyInAnyOrder
                OUTPUTS.map { "$folder/$it" }.map { it to caseFileUrl(it) }
            coVerify {
                cmsApiClient.completeUploads(
                    TEST_SERVICE_BEARER,
                    "ART-DONE",
                    match { it.uids.sorted() == OUTPUTS.map { "uid-$it" }.sorted() }
                )
            }
        }

        "charges a completed job as an articulation" {
            val created = createJob(request(caseCode = "ART-CHARGE")).body()
            startJob(created.id)
            callback(created.id)
            val job = workflowJobRepository.findOneByUid(created.id).shouldNotBeNull()
            job.pollerName shouldBe POLLER_CHARGE

            workflowJobService.charge(job)

            coVerify(exactly = 1) {
                cmsApiClient.performMeteredAction(
                    TEST_SERVICE_BEARER,
                    "ART-CHARGE",
                    MeteredActionRequestDto("AI_ARTICULATION", "AI_ARTICULATION:${created.id}")
                )
            }
            workflowJobRepository.findOneByUid(created.id).shouldNotBeNull().pollerName shouldBe null
        }

        "keeps the internal endpoints behind the shared key" {
            val created = createJob().body()
            startJob(created.id)

            shouldThrow<HttpClientResponseException> { outputUrls(created.id, apiKey = null) }
                .status shouldBe HttpStatus.UNAUTHORIZED

            // The filter matches by path and the controller is anonymous, so a path missing from the filter is open.
            shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/articulation/${created.id}/callback", JobCallbackDto("Completed")),
                    Unit::class.java
                )
            }.status shouldBe HttpStatus.UNAUTHORIZED

            readJob(created.id).body().status shouldBe "Started"
        }

        "is not reachable through the segmentation routes" {
            val created = createJob().body()

            shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/segmentation/${created.id}/start", StartArticulationRequestDto())
                        .bearerAuth(TEST_TOKEN),
                    String::class.java
                )
            }.status shouldBe HttpStatus.NOT_FOUND

            shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.GET<Any>("/v1/segmentation/${created.id}").bearerAuth(TEST_TOKEN),
                    JobResponseDto::class.java
                )
            }.status shouldBe HttpStatus.NOT_FOUND

            startJob(created.id).status() shouldBe HttpStatus.OK

            shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/segmentation/${created.id}/callback", JobCallbackDto("Completed"))
                        .header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
                    Unit::class.java
                )
            }.status shouldBe HttpStatus.NOT_FOUND

            readJob(created.id).body().status shouldBe "Started"
        }

        "takes its own permission, not the segmentation one" {
            shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/articulation", request()),
                    JobCreatedResponseDto::class.java
                )
            }.status shouldBe HttpStatus.UNAUTHORIZED

            listOf(TEST_TOKEN_WITHOUT_PERMISSION, TEST_TOKEN).forEach { token ->
                shouldThrow<HttpClientResponseException> {
                    client.toBlocking().exchange(
                        HttpRequest.POST("/v1/articulation", request()).bearerAuth(token),
                        JobCreatedResponseDto::class.java
                    )
                }.status shouldBe HttpStatus.FORBIDDEN
            }

            shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/segmentation", request()).bearerAuth(TEST_ARTICULATION_TOKEN),
                    JobCreatedResponseDto::class.java
                )
            }.status shouldBe HttpStatus.FORBIDDEN
        }
    }
}
