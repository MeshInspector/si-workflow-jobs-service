package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.micronaut.context.env.Environment
import io.micronaut.core.type.Argument
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.slot
import io.smileinspector.workflowjobs.auth.apikey.INTERNAL_API_KEY_HEADER
import io.smileinspector.workflowjobs.client.CmsApiClient
import io.smileinspector.workflowjobs.client.dto.CaseDto
import io.smileinspector.workflowjobs.client.dto.CaseFilePathsDto
import io.smileinspector.workflowjobs.client.dto.CaseUploadsCompleteDto
import io.smileinspector.workflowjobs.client.dto.JobEventDto
import io.smileinspector.workflowjobs.client.dto.MeteredActionRequestDto
import io.smileinspector.workflowjobs.dto.JobCallbackDto
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.JobResponseDto
import io.smileinspector.workflowjobs.dto.OutputUrlsRequestDto
import io.smileinspector.workflowjobs.dto.OutputUrlsResponseDto
import io.smileinspector.workflowjobs.dto.segmentation.CreateSegmentationRequestDto
import io.smileinspector.workflowjobs.dto.segmentation.StartSegmentationRequestDto
import io.smileinspector.workflowjobs.entity.IdempotencyRecord
import io.smileinspector.workflowjobs.mock.OTHER_ACCOUNT
import io.smileinspector.workflowjobs.mock.TEST_ACCOUNT_UID
import io.smileinspector.workflowjobs.mock.TEST_INTERNAL_API_KEY
import io.smileinspector.workflowjobs.mock.TEST_ROOT_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_SERVICE_BEARER
import io.smileinspector.workflowjobs.mock.TEST_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_USER_UID
import io.smileinspector.workflowjobs.mock.caseFileUrl
import io.smileinspector.workflowjobs.mock.resetToDefaults
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.META_CYLINDRICAL_MODEL_ID
import io.smileinspector.workflowjobs.model.META_OCCLUSAL_MODEL_ID
import io.smileinspector.workflowjobs.repository.IdempotencyRepository
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import io.smileinspector.workflowjobs.service.IDEMPOTENCY_KEY_HEADER
import io.smileinspector.workflowjobs.service.IdempotencyService
import io.smileinspector.workflowjobs.service.LambdaInvoker
import io.smileinspector.workflowjobs.service.POLLER_CHARGE
import io.smileinspector.workflowjobs.service.PresignedUploader
import io.smileinspector.workflowjobs.service.WorkflowJobService
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.flow.toList

private const val CASE = "SEG-CASE"
private val SCANS = listOf("scans/upper.ply", "scans/lower.ply")

@MicronautTest(transactional = false, environments = [Environment.TEST])
class SegmentationJobsControllerTest(
    @param:Client("/") val client: HttpClient,
    private val workflowJobRepository: WorkflowJobRepository,
    private val idempotencyRepository: IdempotencyRepository,
    private val idempotencyService: IdempotencyService,
    private val lambdaInvoker: LambdaInvoker,
    private val cmsApiClient: CmsApiClient,
    private val presignedUploader: PresignedUploader,
    private val workflowJobService: WorkflowJobService
) : StringSpec() {

    private var cases = 0

    private fun newCase() = "SEG-${++cases}"

    /** The service builds the fingerprint, so the planted claim matches a real request. */
    private fun inFlightClaim(key: String, request: CreateSegmentationRequestDto) = IdempotencyRecord.claim(
        scope = TEST_USER_UID.toString(),
        idempotencyKey = key,
        requestFingerprint = idempotencyService.fingerprintOf("POST /v1/segmentation", request),
        leaseDuration = Duration.ofSeconds(120)
    )

    private fun createJob(
        fileNames: List<String> = SCANS,
        caseCode: String = CASE,
        idempotencyKey: String? = null,
        referenceId: String? = null,
        fileReferenceIds: List<String?> = emptyList(),
        token: String = TEST_TOKEN
    ) = client.toBlocking().exchange(
        HttpRequest.POST(
            "/v1/segmentation",
            CreateSegmentationRequestDto(
                caseCode = caseCode,
                files = fileNames.mapIndexed { index, name ->
                    CreateSegmentationRequestDto.FileDto(path = name, referenceId = fileReferenceIds.getOrNull(index))
                },
                referenceId = referenceId
            )
        ).bearerAuth(token)
            .let { if (idempotencyKey == null) it else it.header(IDEMPOTENCY_KEY_HEADER, idempotencyKey) },
        JobCreatedResponseDto::class.java
    )

    private fun jaw(path: String, role: String?, occlusalDirection: List<Double>? = null) =
        CreateSegmentationRequestDto.FileDto(path = path, role = role, occlusalDirection = occlusalDirection)

    private fun createJobOf(files: List<CreateSegmentationRequestDto.FileDto>) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/segmentation", CreateSegmentationRequestDto(caseCode = CASE, files = files))
            .bearerAuth(TEST_TOKEN),
        JobCreatedResponseDto::class.java
    )

    private fun startJob(
        jobId: String,
        idempotencyKey: String? = null,
        occlusalModelId: String? = null,
        cylindricalModelId: String? = null,
        metadata: Map<String, Any?>? = null,
        token: String = TEST_TOKEN
    ) = client.toBlocking().exchange(
        HttpRequest.POST(
            "/v1/segmentation/$jobId/start",
            StartSegmentationRequestDto(occlusalModelId, cylindricalModelId, metadata)
        ).bearerAuth(token)
            .let { if (idempotencyKey == null) it else it.header(IDEMPOTENCY_KEY_HEADER, idempotencyKey) },
        String::class.java
    )

    private fun outputUrls(
        jobId: String,
        filePaths: List<String> = listOf("labels/result.bin"),
        apiKey: String? = TEST_INTERNAL_API_KEY
    ) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/segmentation/$jobId/output/presigned-urls", OutputUrlsRequestDto(filePaths))
            .let { if (apiKey == null) it else it.header(INTERNAL_API_KEY_HEADER, apiKey) },
        OutputUrlsResponseDto::class.java
    )

    private fun callback(
        jobId: String,
        status: String = "Completed",
        error: JobCallbackDto.ErrorDto? = null
    ) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/segmentation/$jobId/callback", JobCallbackDto(status, error))
            .header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
        Unit::class.java
    )

    private fun readJob(jobId: String, token: String = TEST_TOKEN) = client.toBlocking().exchange(
        HttpRequest.GET<Any>("/v1/segmentation/$jobId").bearerAuth(token),
        JobResponseDto::class.java
    )

    private fun findJobs(query: String) = client.toBlocking().retrieve(
        HttpRequest.GET<Any>("/v1/segmentation?$query").bearerAuth(TEST_TOKEN),
        Argument.listOf(JobResponseDto::class.java)
    )

    private suspend fun stored(jobId: String) = workflowJobRepository.findOneByUid(jobId).shouldNotBeNull()

    private fun lastWorkerPayload(): String {
        val dispatched = mutableListOf<String>()
        coVerify { lambdaInvoker.invokeAsync(any(), capture(dispatched)) }
        return dispatched.last()
    }

    init {
        "registers a job on files already in a case, checked with the caller's own token" {
            val case = newCase()

            val response = createJob(caseCode = case)

            response.status() shouldBe HttpStatus.CREATED
            coVerify { cmsApiClient.downloadUrls("Bearer $TEST_TOKEN", case, CaseFilePathsDto(SCANS), false) }
            val job = stored(response.body().id)
            job.caseCode shouldBe case
        }

        "runs a root admin's job for the case's own account, with what that account needs on the case" {
            coEvery { cmsApiClient.getCase("Bearer $TEST_ROOT_TOKEN", "ROOT-CASE") } returns CaseDto(OTHER_ACCOUNT)
            try {
                val created = createJob(caseCode = "ROOT-CASE", token = TEST_ROOT_TOKEN).body()

                val job = workflowJobRepository.findOneByUid(created.id).shouldNotBeNull()
                job.accountUid shouldBe OTHER_ACCOUNT
                startJob(created.id, token = TEST_ROOT_TOKEN).status() shouldBe HttpStatus.OK
                readJob(created.id, TEST_ROOT_TOKEN).body().status shouldBe JobStatus.STARTED.value
                shouldThrow<HttpClientResponseException> { readJob(created.id) }.status shouldBe HttpStatus.NOT_FOUND
            } finally {
                cmsApiClient.resetToDefaults()
            }
        }

        "finds the jobs of a case, newest first, and only those in the status asked for" {
            val case = newCase()
            val first = createJob(caseCode = case).body().id
            val second = createJob(caseCode = case).body().id
            startJob(first)

            findJobs("caseCode=$case").map { it.id } shouldBe listOf(second, first)
            findJobs("caseCode=$case&status=Started").map { it.id } shouldBe listOf(first)
            findJobs("caseCode=${newCase()}").shouldBeEmpty()
            shouldThrow<HttpClientResponseException> { findJobs("caseCode=$case&status=Lost") }
                .status shouldBe HttpStatus.BAD_REQUEST
        }

        "rejects a path that escapes the case" {
            listOf("../../etc/passwd", "/scans/upper.ply", "scans\\upper.ply").forEach { path ->
                shouldThrow<HttpClientResponseException> { createJob(listOf(path)) }
                    .status shouldBe HttpStatus.BAD_REQUEST
            }
        }

        "refuses a file the case does not hold, or a case the caller cannot read, and leaves no job behind" {
            val before = workflowJobRepository.findByAccount(TEST_ACCOUNT_UID.toString(), null, null, null).toList().size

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

            workflowJobRepository.findByAccount(TEST_ACCOUNT_UID.toString(), null, null, null).toList().size shouldBe before
        }

        "rejects a blank file name" {
            shouldThrow<HttpClientResponseException> { createJob(listOf(" ")) }
                .status shouldBe HttpStatus.BAD_REQUEST
        }

        "rejects an empty file list" {
            shouldThrow<HttpClientResponseException> { createJob(emptyList()) }
                .status shouldBe HttpStatus.BAD_REQUEST
        }

        "rejects more files than the per-job limit" {
            shouldThrow<HttpClientResponseException> { createJob((1..65).map { "file-$it.ply" }) }
                .status shouldBe HttpStatus.BAD_REQUEST
        }

        "rejects duplicate file names" {
            shouldThrow<HttpClientResponseException> { createJob(listOf("upper.ply", "upper.ply")) }
                .status shouldBe HttpStatus.BAD_REQUEST
        }

        "sends the worker both jaws of one job, each with its role and its own direction" {
            val created = createJobOf(
                listOf(
                    jaw("scans/upper.ply", "Upper", listOf(0.0, 0.0, -1.0)),
                    jaw("scans/lower.ply", "lower")
                )
            ).body()

            startJob(created.id).status() shouldBe HttpStatus.OK

            val payload = lastWorkerPayload()
            payload shouldContain """"download_url":"${caseFileUrl("scans/upper.ply")}","role":"upper",""" +
                """"occlusal_direction":[0.0,0.0,-1.0]"""
            payload shouldContain """"download_url":"${caseFileUrl("scans/lower.ply")}","role":"lower"}"""
        }

        "leaves roles off the worker's payload for a job without them" {
            val created = createJob().body()

            startJob(created.id).status() shouldBe HttpStatus.OK

            lastWorkerPayload() shouldNotContain "role"
        }

        "rejects roles on some files only, a jaw twice, a role that is no jaw, and a direction without a role" {
            listOf(
                listOf(jaw("scans/upper.ply", "upper"), jaw("scans/lower.ply", null)),
                listOf(jaw("scans/upper.ply", "upper"), jaw("scans/lower.ply", "UPPER")),
                listOf(jaw("scans/upper.ply", "left")),
                listOf(jaw("scans/upper.ply", null, listOf(0.0, 0.0, 1.0)))
            ).forEach { files ->
                shouldThrow<HttpClientResponseException> { createJobOf(files) }
                    .status shouldBe HttpStatus.BAD_REQUEST
            }
        }

        "rejects one idempotency key reused across two jobs" {
            val first = createJob().body()
            val second = createJob().body()
            val key = UUID.randomUUID().toString()

            startJob(first.id, idempotencyKey = key)

            shouldThrow<HttpClientResponseException> {
                startJob(second.id, idempotencyKey = key)
            }.status shouldBe HttpStatus.UNPROCESSABLE_ENTITY
        }

        "works without an idempotency key" {
            val first = createJob()
            val second = createJob()

            second.body().id shouldNotBe first.body().id
        }

        "refuses a key another request still holds, and says how soon to come back" {
            val key = UUID.randomUUID().toString()
            val request = CreateSegmentationRequestDto(
                CASE,
                listOf(CreateSegmentationRequestDto.FileDto("scans/upper.ply", null)),
                null
            )
            idempotencyRepository.claim(inFlightClaim(key, request)) shouldBe true

            val exception = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/segmentation", request)
                        .bearerAuth(TEST_TOKEN)
                        .header(IDEMPOTENCY_KEY_HEADER, key),
                    JobCreatedResponseDto::class.java
                )
            }

            exception.status shouldBe HttpStatus.CONFLICT
            exception.response.header("Retry-After") shouldBe "1"
        }

        "replays the stored response when an idempotency key is reused" {
            val key = UUID.randomUUID().toString()

            val first = createJob(idempotencyKey = key)
            val second = createJob(idempotencyKey = key)

            second.body().id shouldBe first.body().id
            second.header(IDEMPOTENT_REPLAYED_HEADER) shouldBe "true"
        }

        "answers a start with 200 and no body, and moves the job to Started" {
            val created = createJob().body()

            val started = startJob(created.id)

            started.status() shouldBe HttpStatus.OK
            started.body() shouldBe null
            readJob(created.id).body().status shouldBe "Started"
        }

        "replays a start that is retried with the same key, without starting twice" {
            val created = createJob().body()
            val key = UUID.randomUUID().toString()

            startJob(created.id, idempotencyKey = key).status() shouldBe HttpStatus.OK

            val replayed = startJob(created.id, idempotencyKey = key)

            replayed.status() shouldBe HttpStatus.OK
            replayed.header(IDEMPOTENT_REPLAYED_HEADER) shouldBe "true"
            readJob(created.id).body().status shouldBe "Started"
        }

        "rejects the same key used with different model overrides" {
            val created = createJob().body()
            val key = UUID.randomUUID().toString()

            startJob(created.id, idempotencyKey = key)

            shouldThrow<HttpClientResponseException> {
                startJob(created.id, idempotencyKey = key, occlusalModelId = "stage1_occlusal_model_v1")
            }.status shouldBe HttpStatus.UNPROCESSABLE_ENTITY
        }

        "rejects the same key used with different metadata" {
            val created = createJob().body()
            val key = UUID.randomUUID().toString()

            startJob(created.id, idempotencyKey = key)

            shouldThrow<HttpClientResponseException> {
                startJob(created.id, idempotencyKey = key, metadata = mapOf("method" to "occlusal"))
            }.status shouldBe HttpStatus.UNPROCESSABLE_ENTITY
        }

        "hands out an upload URL into the job's input folder for a file named for upload, and completes it at start" {
            val case = newCase()
            val created = client.toBlocking().exchange(
                HttpRequest.POST(
                    "/v1/segmentation",
                    CreateSegmentationRequestDto(case, listOf(CreateSegmentationRequestDto.FileDto(name = "upper.ctm")))
                ).bearerAuth(TEST_TOKEN),
                JobCreatedResponseDto::class.java
            ).body()

            val path = "segmentation/${created.id}/input/upper.ctm"
            created.files.map { it.name to it.uploadUrl } shouldBe listOf("upper.ctm" to caseFileUrl(path))
            coVerify { cmsApiClient.uploadUrls("Bearer $TEST_TOKEN", case, CaseFilePathsDto(listOf(path)), false) }
            readJob(created.id).body().input.map { it.name } shouldBe listOf(path)

            startJob(created.id).status() shouldBe HttpStatus.OK

            coVerify {
                cmsApiClient.completeUploads(TEST_SERVICE_BEARER, case, CaseUploadsCompleteDto(listOf("uid-upper.ctm")))
            }
            lastWorkerPayload() shouldContain """"download_url":"${caseFileUrl(path)}""""
        }

        "refuses a file with both a path and a name, or with neither" {
            listOf(
                CreateSegmentationRequestDto.FileDto(path = "scans/upper.ply", name = "upper.ctm"),
                CreateSegmentationRequestDto.FileDto()
            ).forEach { file ->
                shouldThrow<HttpClientResponseException> {
                    client.toBlocking().exchange(
                        HttpRequest.POST("/v1/segmentation", CreateSegmentationRequestDto(CASE, listOf(file)))
                            .bearerAuth(TEST_TOKEN),
                        JobCreatedResponseDto::class.java
                    )
                }.status shouldBe HttpStatus.BAD_REQUEST
            }
        }

        "sends the worker download URLs from the case, asked for with the job's own token" {
            val case = newCase()
            val created = createJob(caseCode = case).body()

            startJob(created.id).status() shouldBe HttpStatus.OK

            coVerify { cmsApiClient.downloadUrls(TEST_SERVICE_BEARER, case, CaseFilePathsDto(SCANS), true) }
            val payload = lastWorkerPayload()
            SCANS.forEach { payload shouldContain """"download_url":"${caseFileUrl(it)}"""" }
        }

        "records the inputs, the start request and the meta in request.json next to the result" {
            val case = newCase()
            val created = createJob(caseCode = case).body()

            startJob(created.id, metadata = mapOf("method" to "occlusal")).status() shouldBe HttpStatus.OK

            val path = "segmentation/${created.id}/request.json"
            val record = slot<ByteArray>()
            coVerify {
                cmsApiClient.uploadUrls(TEST_SERVICE_BEARER, case, CaseFilePathsDto(listOf(path)), true)
                presignedUploader.put(caseFileUrl(path), capture(record))
                cmsApiClient.completeUploads(TEST_SERVICE_BEARER, case, CaseUploadsCompleteDto(listOf("uid-request.json")))
            }
            val json = record.captured.decodeToString()
            json shouldContain """"jobId":"${created.id}""""
            json shouldContain """"path":"scans/upper.ply""""
            json shouldContain """"method":"occlusal""""
            json shouldContain """"occlusalModelId":"""
        }

        "starts the job even when request.json cannot be written" {
            val created = createJob().body()
            coEvery { presignedUploader.put(any(), any()) } throws IllegalStateException("Upload answered 403")

            try {
                startJob(created.id).status() shouldBe HttpStatus.OK
            } finally {
                coEvery { presignedUploader.put(any(), any()) } returns Unit
            }
            workflowJobRepository.findOneByUid(created.id).shouldNotBeNull().status shouldBe JobStatus.STARTED
        }

        "logs the start and the failure of a job to the case history as the job's user" {
            val created = createJob().body()
            startJob(created.id)
            callback(created.id, "Failed", JobCallbackDto.ErrorDto("MeshDecodeError", "upper.ply is not a mesh"))

            coVerify(exactly = 1) {
                cmsApiClient.logJobEvent(TEST_SERVICE_BEARER, any(), JobEventDto("STARTED", "SEGMENTATION", created.id))
            }
            coVerify(exactly = 1) {
                cmsApiClient.logJobEvent(
                    TEST_SERVICE_BEARER,
                    any(),
                    JobEventDto("FAILED", "SEGMENTATION", created.id, "MeshDecodeError: upper.ply is not a mesh")
                )
            }
        }

        "starts the job even when the case history cannot be written" {
            val created = createJob().body()
            coEvery { cmsApiClient.logJobEvent(any(), any(), any()) } throws IllegalStateException("CMS answered 500")

            try {
                startJob(created.id).status() shouldBe HttpStatus.OK
            } finally {
                cmsApiClient.resetToDefaults()
            }
            stored(created.id).status shouldBe JobStatus.STARTED
        }

        "hands the caller's metadata to the worker as it arrived" {
            val created = createJob().body()

            startJob(
                created.id,
                metadata = mapOf(
                    "method" to "cylindrical",
                    "jawType" to "Upper",
                    "occlusal" to listOf(0.0, 0.0, 1.0),
                    "unwrap" to mapOf("widthPx" to 640, "debug" to false)
                )
            ).status() shouldBe HttpStatus.OK

            val payload = lastWorkerPayload()
            payload shouldContain """"metadata":{"""
            payload shouldContain """"method":"cylindrical""""
            payload shouldContain """"jawType":"Upper""""
            payload shouldContain """"occlusal":[0.0,0.0,1.0]"""
            payload shouldContain """"unwrap":{"widthPx":640,"debug":false}"""
        }

        "leaves metadata off the worker's payload when the caller sent none" {
            val created = createJob().body()

            startJob(created.id).status() shouldBe HttpStatus.OK

            lastWorkerPayload() shouldNotContain "metadata"
        }

        "refuses a start whose event outgrows a Lambda invocation, and leaves the job Created" {
            val created = createJob().body()

            val exception = shouldThrow<HttpClientResponseException> {
                startJob(created.id, metadata = mapOf("blob" to "x".repeat(256 * 1024)))
            }

            exception.status shouldBe HttpStatus.BAD_REQUEST
            exception.message shouldContain "metadata too large"
            readJob(created.id).body().status shouldBe "Created"
        }

        "refuses metadata that is not a JSON object" {
            val created = createJob().body()

            listOf("""{"metadata": [1, 2, 3]}""", """{"metadata": "postprocess"}""", """{"metadata": 1}""")
                .forEach { body ->
                    shouldThrow<HttpClientResponseException> {
                        client.toBlocking().exchange(
                            HttpRequest.POST("/v1/segmentation/${created.id}/start", body)
                                .contentType(MediaType.APPLICATION_JSON)
                                .bearerAuth(TEST_TOKEN),
                            String::class.java
                        )
                    }.status shouldBe HttpStatus.BAD_REQUEST
                }

            readJob(created.id).body().status shouldBe "Created"
        }

        "echoes the referenceId of the job and of every input file" {
            val created = createJob(
                referenceId = "case-42",
                fileReferenceIds = listOf("scan-upper", "scan-lower")
            ).body()

            val body = readJob(created.id).body()
            body.referenceId shouldBe "case-42"
            body.input.map { it.name } shouldBe SCANS
            body.input.map { it.referenceId } shouldBe listOf("scan-upper", "scan-lower")
        }

        "leaves both referenceIds absent when the caller sends none" {
            val created = createJob(listOf("scans/upper.ply")).body()

            val body = readJob(created.id).body()
            body.referenceId shouldBe null
            body.input.first().referenceId shouldBe null
        }

        "accepts a path into a nested folder of the case" {
            val created = createJob(listOf("scans/2026/upper.ply")).body()

            readJob(created.id).body().input.map { it.name } shouldBe listOf("scans/2026/upper.ply")
        }

        "keeps download URLs off a job that is not Completed, without asking the case" {
            val case = newCase()
            val created = createJob(caseCode = case).body()
            startJob(created.id)

            val body = readJob(created.id).body()

            body.input.map { it.name to it.downloadUrl } shouldBe SCANS.map { it to null }
            coVerify(exactly = 1) { cmsApiClient.downloadUrls("Bearer $TEST_TOKEN", case, any(), any()) }
        }

        "accepts explicit model overrides" {
            val created = createJob().body()

            startJob(
                created.id,
                occlusalModelId = "stage1_occlusal_model_v1",
                cylindricalModelId = "stage2_cylindrical_model_v2"
            ).status() shouldBe HttpStatus.OK
        }

        "accepts an override whose type does not match the slot" {
            val created = createJob().body()

            startJob(created.id, occlusalModelId = "stage2_cylindrical_model_v2").status() shouldBe HttpStatus.OK
        }

        "returns 400 for an unknown model override" {
            val created = createJob().body()

            val exception = shouldThrow<HttpClientResponseException> {
                startJob(created.id, occlusalModelId = "does-not-exist")
            }

            exception.status shouldBe HttpStatus.BAD_REQUEST
        }

        "returns 400 for an unknown cylindric model override" {
            val created = createJob().body()

            val exception = shouldThrow<HttpClientResponseException> {
                startJob(created.id, cylindricalModelId = "does-not-exist")
            }

            exception.status shouldBe HttpStatus.BAD_REQUEST
        }

        "records the model ids the job actually ran with" {
            val created = createJob().body()

            startJob(created.id, occlusalModelId = "stage1_occlusal_model_v1")

            val job = workflowJobRepository.findOneByUid(created.id).shouldNotBeNull()
            job.meta[META_OCCLUSAL_MODEL_ID] shouldBe "stage1_occlusal_model_v1"
            job.meta[META_CYLINDRICAL_MODEL_ID] shouldBe "stage2_cylindrical_model_v2"
        }

        "refuses to start a job twice" {
            val created = createJob().body()
            startJob(created.id)

            val exception = shouldThrow<HttpClientResponseException> { startJob(created.id) }

            exception.status shouldBe HttpStatus.CONFLICT
        }

        "reports Created with an empty output before the job starts" {
            val created = createJob().body()

            val body = readJob(created.id).body()
            body.id shouldBe created.id
            body.status shouldBe "Created"
            body.output.shouldBeEmpty()
        }

        "returns download URLs from the case, asked for with the reader's token, once Completed" {
            val case = newCase()
            val created = createJob(caseCode = case).body()
            val result = "segmentation/${created.id}/result/labels/result.bin"
            startJob(created.id)
            outputUrls(created.id, listOf("labels/result.bin"))

            callback(created.id, "Completed").status() shouldBe HttpStatus.NO_CONTENT

            val body = readJob(created.id).body()
            body.status shouldBe "Completed"
            body.input.map { it.downloadUrl } shouldBe SCANS.map { caseFileUrl(it) }
            body.output.map { Triple(it.id, it.name, it.downloadUrl) } shouldBe
                listOf(Triple("uid-result.bin", result, caseFileUrl(result)))
            coVerify { cmsApiClient.downloadUrls("Bearer $TEST_TOKEN", case, CaseFilePathsDto(SCANS + result), false) }
        }

        "leaves download URLs null for a reader who can no longer read the case" {
            val created = createJob().body()
            startJob(created.id)
            outputUrls(created.id, listOf("labels.bin"))
            callback(created.id, "Completed")

            coEvery { cmsApiClient.downloadUrls(any(), any(), any(), any()) } returns null
            val body = try {
                readJob(created.id).body()
            } finally {
                cmsApiClient.resetToDefaults()
            }

            body.status shouldBe "Completed"
            (body.input.map { it.downloadUrl } + body.output.map { it.downloadUrl }).forEach { it shouldBe null }
        }

        "reports every output file the pipeline registered, by its path in the case" {
            val created = createJob().body()
            startJob(created.id)
            outputUrls(created.id, listOf("labels.bin", "meta/report.json"))

            callback(created.id, "Completed")

            readJob(created.id).body().output.map { it.name } shouldBe
                listOf("labels.bin", "meta/report.json").map { "segmentation/${created.id}/result/$it" }
        }

        "marks the uploads complete in the case and hands the job to the charge poller" {
            val case = newCase()
            val created = createJob(caseCode = case).body()
            startJob(created.id)
            outputUrls(created.id, listOf("labels.bin", "meta/report.json"))

            callback(created.id, "Completed")

            coVerify {
                cmsApiClient.completeUploads(
                    TEST_SERVICE_BEARER,
                    case,
                    match { it.uids.sorted() == listOf("uid-labels.bin", "uid-report.json") }
                )
            }
            stored(created.id).pollerName shouldBe POLLER_CHARGE
            workflowJobRepository.findPolling(POLLER_CHARGE).map { it.uid } shouldContain created.id
        }

        "fails the job when CMS cannot find the case to mark the uploads complete" {
            val created = createJob().body()
            startJob(created.id)
            outputUrls(created.id, listOf("labels.bin"))

            coEvery { cmsApiClient.completeUploads(any(), any(), any()) } returns HttpResponse.notFound()
            try {
                callback(created.id)
            } finally {
                cmsApiClient.resetToDefaults()
            }

            stored(created.id).status shouldBe JobStatus.FAILED
            stored(created.id).pollerName shouldBe null
        }

        "refuses output URLs when CMS cannot find the case" {
            val created = createJob().body()
            startJob(created.id)

            coEvery { cmsApiClient.uploadUrls(any(), any(), any(), any()) } returns null
            try {
                shouldThrow<HttpClientResponseException> { outputUrls(created.id) }.status shouldBe HttpStatus.BAD_REQUEST
            } finally {
                cmsApiClient.resetToDefaults()
            }
        }

        "charges a completed job as a segmentation, then stops polling it" {
            val case = newCase()
            val created = createJob(caseCode = case).body()
            startJob(created.id)
            callback(created.id, "Completed")

            workflowJobService.charge(stored(created.id))

            coVerify(exactly = 1) {
                cmsApiClient.performMeteredAction(
                    TEST_SERVICE_BEARER,
                    case,
                    MeteredActionRequestDto("AI_SEGMENTATION", "AI_SEGMENTATION:${created.id}")
                )
            }
            stored(created.id).pollerName shouldBe null
        }

        "creates no output file before the pipeline asks for one" {
            val case = newCase()
            val created = createJob(caseCode = case).body()
            startJob(created.id)

            callback(created.id, "Completed")

            readJob(created.id).body().output.shouldBeEmpty()
            coVerify(exactly = 0) { cmsApiClient.completeUploads(any(), case, match { "uid-request.json" !in it.uids }) }
        }

        "reports Failed with an empty output when the callback fails, and charges nothing" {
            val created = createJob().body()
            startJob(created.id)

            callback(created.id, "Failed")

            val body = readJob(created.id).body()
            body.status shouldBe "Failed"
            body.output.shouldBeEmpty()
            stored(created.id).pollerName shouldBe null
        }

        "hands the worker's own reason to the client that polls" {
            val created = createJob().body()
            startJob(created.id)

            callback(
                created.id,
                "Failed",
                JobCallbackDto.ErrorDto("MeshDecodeError", "upper.ply is not a mesh")
            )

            readJob(created.id).body().error shouldBe "MeshDecodeError: upper.ply is not a mesh"
        }

        "reports the job's own timestamps through the lifecycle" {
            val created = createJob().body()

            readJob(created.id).body().let {
                it.createdAt.isNotBlank() shouldBe true
                it.startedAt shouldBe null
                it.finishedAt shouldBe null
            }

            startJob(created.id)
            readJob(created.id).body().startedAt.shouldNotBeNull()

            callback(created.id, "Completed")
            readJob(created.id).body().finishedAt.shouldNotBeNull()
        }

        "leaves error null while the job has not failed" {
            val created = createJob().body()

            readJob(created.id).body().error shouldBe null
        }

        "ignores a duplicated callback" {
            val created = createJob().body()
            startJob(created.id)

            callback(created.id, "Completed")
            callback(created.id, "Failed").status() shouldBe HttpStatus.NO_CONTENT

            readJob(created.id).body().status shouldBe "Completed"
        }

        "returns 404 for an unknown job" {
            val exception = shouldThrow<HttpClientResponseException> { readJob(UUID.randomUUID().toString()) }

            exception.status shouldBe HttpStatus.NOT_FOUND
        }

        "does not swallow the model registry, which sits at the same depth" {
            val body = client.toBlocking().retrieve(
                HttpRequest.GET<Any>("/v1/segmentation/models").bearerAuth(TEST_TOKEN)
            )

            body shouldContain "models"
        }
    }
}
