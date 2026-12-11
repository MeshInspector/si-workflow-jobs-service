package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.mockk.coVerify
import io.smileinspector.workflowjobs.auth.apikey.INTERNAL_API_KEY_HEADER
import io.smileinspector.workflowjobs.client.CmsApiClient
import io.smileinspector.workflowjobs.client.dto.CaseFilePathsDto
import io.smileinspector.workflowjobs.dto.JobCallbackDto
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.OutputUrlsRequestDto
import io.smileinspector.workflowjobs.dto.OutputUrlsResponseDto
import io.smileinspector.workflowjobs.dto.segmentation.CreateSegmentationRequestDto
import io.smileinspector.workflowjobs.mock.TEST_INTERNAL_API_KEY
import io.smileinspector.workflowjobs.mock.TEST_SERVICE_BEARER
import io.smileinspector.workflowjobs.mock.TEST_TOKEN
import io.smileinspector.workflowjobs.mock.caseFileUrl
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.META_CYLINDRICAL_MODEL_ID
import io.smileinspector.workflowjobs.model.META_OCCLUSAL_MODEL_ID
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import java.util.UUID

@MicronautTest(transactional = false, environments = [Environment.TEST])
class OutputPresignedUrlsTest(
    @param:Client("/") val client: HttpClient,
    private val workflowJobRepository: WorkflowJobRepository,
    private val cmsApiClient: CmsApiClient
) : StringSpec() {

    private fun createJob() = client.toBlocking().exchange(
        HttpRequest.POST(
            "/v1/segmentation",
            CreateSegmentationRequestDto("CASE-OUT", listOf(CreateSegmentationRequestDto.FileDto("scans/upper.ply")))
        ).bearerAuth(TEST_TOKEN),
        JobCreatedResponseDto::class.java
    ).body()

    private fun startJob(jobId: String) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/segmentation/$jobId/start", null).bearerAuth(TEST_TOKEN),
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

    private fun completeJob(jobId: String) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/segmentation/$jobId/callback", JobCallbackDto(status = "Completed"))
            .header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
        Unit::class.java
    )

    private fun startedJob(): String {
        val created = createJob()
        startJob(created.id)
        return created.id
    }

    init {
        "asks the case for one upload URL per path, under the job's own result folder" {
            val jobId = startedJob()
            val folder = "segmentation/$jobId/result"

            val response = outputUrls(jobId, listOf("labels.bin", "meta/report.json"))

            response.status() shouldBe HttpStatus.CREATED
            response.body().files.map { Triple(it.id, it.name, it.uploadUrl) } shouldContainExactly listOf(
                Triple("uid-labels.bin", "labels.bin", caseFileUrl("$folder/labels.bin")),
                Triple("uid-report.json", "meta/report.json", caseFileUrl("$folder/meta/report.json"))
            )
            coVerify {
                cmsApiClient.uploadUrls(
                    TEST_SERVICE_BEARER,
                    "CASE-OUT",
                    CaseFilePathsDto(listOf("$folder/labels.bin", "$folder/meta/report.json")),
                    true
                )
            }
        }

        "registers a path once, however often the worker asks for it" {
            val jobId = startedJob()

            outputUrls(jobId, listOf("labels.bin"))
            outputUrls(jobId, listOf("labels.bin", "extra.json"))
            completeJob(jobId)

            coVerify {
                cmsApiClient.completeUploads(
                    TEST_SERVICE_BEARER,
                    "CASE-OUT",
                    match { it.uids.sorted() == listOf("uid-extra.json", "uid-labels.bin") }
                )
            }
        }

        "rejects a request without a valid api key" {
            val jobId = startedJob()

            shouldThrow<HttpClientResponseException> { outputUrls(jobId, apiKey = null) }
                .status shouldBe HttpStatus.UNAUTHORIZED
            shouldThrow<HttpClientResponseException> { outputUrls(jobId, apiKey = "wrong-key") }
                .status shouldBe HttpStatus.UNAUTHORIZED
        }

        "refuses to register output files before the job is started" {
            val created = createJob()

            shouldThrow<HttpClientResponseException> { outputUrls(created.id) }
                .status shouldBe HttpStatus.CONFLICT
        }

        "returns 404 for an unknown job" {
            shouldThrow<HttpClientResponseException> { outputUrls(UUID.randomUUID().toString()) }
                .status shouldBe HttpStatus.NOT_FOUND
        }

        "rejects a path that escapes the job's result folder" {
            val jobId = startedJob()

            listOf("../../etc/passwd", "/absolute.bin", "nested\\file.bin", " ").forEach { path ->
                shouldThrow<HttpClientResponseException> { outputUrls(jobId, listOf(path)) }
                    .status shouldBe HttpStatus.BAD_REQUEST
            }
        }

        "rejects an empty and a duplicated path list" {
            val jobId = startedJob()

            shouldThrow<HttpClientResponseException> { outputUrls(jobId, emptyList()) }
                .status shouldBe HttpStatus.BAD_REQUEST
            shouldThrow<HttpClientResponseException> { outputUrls(jobId, listOf("a.bin", "a.bin")) }
                .status shouldBe HttpStatus.BAD_REQUEST
        }

        "stores the failure reason the callback reported" {
            val jobId = startedJob()

            client.toBlocking().exchange(
                HttpRequest.POST(
                    "/v1/segmentation/$jobId/callback",
                    JobCallbackDto(
                        status = "Failed",
                        error = JobCallbackDto.ErrorDto("MeshDecodeError", "scan_0_.ctm is not a mesh")
                    )
                ).header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
                Unit::class.java
            )

            val job = workflowJobRepository.findOneByUid(jobId).shouldNotBeNull()
            job.status shouldBe JobStatus.FAILED
            job.errorMessage shouldBe "MeshDecodeError: scan_0_.ctm is not a mesh"
        }

        "leaves the failure reason empty when the callback carries none" {
            val jobId = startedJob()

            completeJob(jobId)

            workflowJobRepository.findOneByUid(jobId).shouldNotBeNull().errorMessage shouldBe null
        }

        "records the models that ran and keeps them out of the response" {
            val created = createJob()
            startJob(created.id)

            val job = workflowJobRepository.findOneByUid(created.id).shouldNotBeNull()
            job.meta[META_OCCLUSAL_MODEL_ID] shouldBe "stage1_occlusal_model_v2"
            job.meta[META_CYLINDRICAL_MODEL_ID] shouldBe "stage2_cylindrical_model_v2"

            val statusBody = client.toBlocking().retrieve(
                HttpRequest.GET<Any>("/v1/segmentation/${created.id}").bearerAuth(TEST_TOKEN)
            )
            statusBody.contains("meta") shouldBe false
            statusBody.contains("stage1_occlusal_model_v2") shouldBe false
        }
    }
}
