package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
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
import io.mockk.coVerify
import io.smileinspector.workflowjobs.auth.apikey.INTERNAL_API_KEY_HEADER
import io.smileinspector.workflowjobs.client.CmsApiClient
import io.smileinspector.workflowjobs.client.dto.MeteredActionRequestDto
import io.smileinspector.workflowjobs.dto.JobCallbackDto
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.JobResponseDto
import io.smileinspector.workflowjobs.dto.OutputUrlsRequestDto
import io.smileinspector.workflowjobs.dto.OutputUrlsResponseDto
import io.smileinspector.workflowjobs.dto.finalposition.CreateFinalPositionRequestDto
import io.smileinspector.workflowjobs.dto.finalposition.StartFinalPositionRequestDto
import io.smileinspector.workflowjobs.dto.segmentation.CreateSegmentationRequestDto
import io.smileinspector.workflowjobs.mock.TEST_FINAL_POSITION_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_SERVICE_BEARER
import io.smileinspector.workflowjobs.mock.TEST_INTERNAL_API_KEY
import io.smileinspector.workflowjobs.mock.TEST_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_TOKEN_WITHOUT_PERMISSION
import io.smileinspector.workflowjobs.mock.caseFileUrl
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.META_FINAL_POSITION_MODEL_ID
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import io.smileinspector.workflowjobs.service.IDEMPOTENCY_KEY_HEADER
import io.smileinspector.workflowjobs.service.LambdaInvoker
import io.smileinspector.workflowjobs.service.POLLER_CHARGE
import io.smileinspector.workflowjobs.service.WorkflowJobService
import java.util.UUID

private const val CASE = "FP-CASE"
private const val ZIP_IN_CASE = "final-position/case.zip"
private const val WORKER = "final-position-worker-test"

@MicronautTest(transactional = false, environments = [Environment.TEST])
class FinalPositionJobsControllerTest(
    @param:Client("/") val client: HttpClient,
    private val workflowJobRepository: WorkflowJobRepository,
    private val lambdaInvoker: LambdaInvoker,
    private val cmsApiClient: CmsApiClient,
    private val workflowJobService: WorkflowJobService
) : StringSpec() {

    private fun request(
        files: List<CreateFinalPositionRequestDto.FileDto> = listOf(CreateFinalPositionRequestDto.FileDto(ZIP_IN_CASE)),
        caseCode: String = CASE
    ) = CreateFinalPositionRequestDto(caseCode = caseCode, files = files)

    private fun createJob(body: CreateFinalPositionRequestDto = request(), token: String = TEST_FINAL_POSITION_TOKEN) =
        client.toBlocking().exchange(
            HttpRequest.POST("/v1/final-position", body).bearerAuth(token),
            JobCreatedResponseDto::class.java
        )

    private fun startJob(
        jobId: String,
        body: StartFinalPositionRequestDto = StartFinalPositionRequestDto(),
        token: String = TEST_FINAL_POSITION_TOKEN,
        idempotencyKey: String? = null
    ) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/final-position/$jobId/start", body).bearerAuth(token)
            .let { if (idempotencyKey == null) it else it.header(IDEMPOTENCY_KEY_HEADER, idempotencyKey) },
        String::class.java
    )

    private fun readJob(jobId: String, route: String = "final-position", token: String = TEST_FINAL_POSITION_TOKEN) =
        client.toBlocking().exchange(
            HttpRequest.GET<Any>("/v1/$route/$jobId").bearerAuth(token),
            JobResponseDto::class.java
        )

    private fun findJobs(token: String) = client.toBlocking().exchange(
        HttpRequest.GET<Any>("/v1/final-position?caseCode=$CASE").bearerAuth(token),
        String::class.java
    )

    private fun internalCall(jobId: String, path: String, body: Any) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/final-position/$jobId/$path", body).header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
        String::class.java
    )

    private fun workerEvents(jobId: String): List<String> {
        val dispatched = mutableListOf<String>()
        coVerify(atLeast = 0) { lambdaInvoker.invokeAsync(WORKER, capture(dispatched)) }
        return dispatched.filter { it.contains(jobId) }
    }

    private fun status(block: () -> Any) = shouldThrow<HttpClientResponseException> { block() }.status

    init {
        "registers a job on a zip already in the case" {
            val response = createJob()

            response.status() shouldBe HttpStatus.CREATED
            readJob(response.body().id).body().let {
                it.status shouldBe JobStatus.CREATED.value
                it.input.map { file -> file.name } shouldContainExactly listOf(ZIP_IN_CASE)
            }
        }

        "answers an upload URL into the job's input folder for a zip named for upload" {
            val created = createJob(request(listOf(CreateFinalPositionRequestDto.FileDto(name = "case.zip")))).body()

            val path = "final-position/${created.id}/input/case.zip"
            created.files.map { it.name to it.uploadUrl } shouldContainExactly listOf("case.zip" to caseFileUrl(path))
        }

        "keeps the caller's reference on the input" {
            val created = createJob(
                request(listOf(CreateFinalPositionRequestDto.FileDto(ZIP_IN_CASE, referenceId = "zip-1")))
            ).body()

            readJob(created.id).body().input.single().referenceId shouldBe "zip-1"
        }

        "takes exactly one zip, whatever the case of its extension" {
            val zip = CreateFinalPositionRequestDto.FileDto(ZIP_IN_CASE)
            status { createJob(request(listOf(zip, CreateFinalPositionRequestDto.FileDto("other.zip")))) } shouldBe
                HttpStatus.BAD_REQUEST
            status { createJob(request(listOf(CreateFinalPositionRequestDto.FileDto("scans/upper.stl")))) } shouldBe
                HttpStatus.BAD_REQUEST
            status { createJob(request(emptyList())) } shouldBe HttpStatus.BAD_REQUEST

            createJob(request(listOf(CreateFinalPositionRequestDto.FileDto("final-position/CASE.ZIP"))))
                .status() shouldBe HttpStatus.CREATED
        }

        "sends the worker the zip and the default model" {
            val created = createJob().body()

            startJob(created.id).status() shouldBe HttpStatus.OK

            val event = workerEvents(created.id).single()
            event shouldContain """"job_type":"final_position""""
            event shouldContain """"models":{"final_position":{"model_id":"pnnext_v15_v2_aws",""" +
                """"function_name":"ml-tooth-positioning-test-pnnext_v15_v2_aws-lambda"}}"""
            event shouldContain """"download_url":"${caseFileUrl(ZIP_IN_CASE)}""""
            event shouldContain "/v1/final-position/${created.id}/callback"
            event shouldContain "/v1/final-position/${created.id}/output/presigned-urls"
            event shouldNotContain "locked_teeth"
            event shouldNotContain "metadata"

            val job = workflowJobRepository.findOneByUid(created.id).shouldNotBeNull()
            job.status shouldBe JobStatus.STARTED
            job.meta[META_FINAL_POSITION_MODEL_ID] shouldBe "pnnext_v15_v2_aws"
        }

        "sends the model, the locked teeth and the metadata a caller named" {
            val created = createJob().body()

            startJob(
                created.id,
                StartFinalPositionRequestDto(modelId = "pnnext_v2_aws", lockedTeeth = listOf(4, 18), metadata = mapOf("k" to "v"))
            )

            val event = workerEvents(created.id).single()
            event shouldContain """"model_id":"pnnext_v2_aws""""
            event shouldContain """"locked_teeth":[4,18]"""
            event shouldContain """"metadata":{"k":"v"}"""
        }

        "refuses a model that is not a final position one, and leaves the job Created" {
            val created = createJob().body()

            listOf("stage1_occlusal_model_v2", "nope").forEach { modelId ->
                status { startJob(created.id, StartFinalPositionRequestDto(modelId = modelId)) } shouldBe
                    HttpStatus.BAD_REQUEST
            }
            readJob(created.id).body().status shouldBe JobStatus.CREATED.value
        }

        "replays a start sent twice with one Idempotency-Key, invoking the worker once" {
            val created = createJob().body()
            val key = UUID.randomUUID().toString()

            startJob(created.id, idempotencyKey = key).status() shouldBe HttpStatus.OK
            val again = startJob(created.id, idempotencyKey = key)

            again.status() shouldBe HttpStatus.OK
            again.header(IDEMPOTENT_REPLAYED_HEADER) shouldBe "true"
            workerEvents(created.id).size shouldBe 1
        }

        "completes on the worker's callback and is charged as a final position" {
            val created = createJob(request(caseCode = "FP-CHARGE")).body()
            startJob(created.id)

            internalCall(created.id, "output/presigned-urls", OutputUrlsRequestDto(listOf("output.json")))
            internalCall(created.id, "callback", JobCallbackDto("Completed"))

            val job = workflowJobRepository.findOneByUid(created.id).shouldNotBeNull()
            job.status shouldBe JobStatus.COMPLETED
            job.pollerName shouldBe POLLER_CHARGE
            readJob(created.id).body().output.map { it.name } shouldContainExactly
                listOf("final-position/${created.id}/result/output.json")

            workflowJobService.charge(job)

            coVerify(exactly = 1) {
                cmsApiClient.performMeteredAction(
                    TEST_SERVICE_BEARER,
                    "FP-CHARGE",
                    MeteredActionRequestDto("AI_FINAL_POSITION", "AI_FINAL_POSITION:${created.id}")
                )
            }
        }

        "keeps final position and segmentation jobs on their own routes" {
            val created = createJob().body()
            status { readJob(created.id, route = "segmentation", token = TEST_TOKEN) } shouldBe HttpStatus.NOT_FOUND

            val segmentation = client.toBlocking().exchange(
                HttpRequest.POST(
                    "/v1/segmentation",
                    CreateSegmentationRequestDto(CASE, listOf(CreateSegmentationRequestDto.FileDto("scans/upper.ply")))
                ).bearerAuth(TEST_TOKEN),
                JobCreatedResponseDto::class.java
            ).body()
            status { readJob(segmentation.id) } shouldBe HttpStatus.NOT_FOUND
        }

        "takes allow_ai_final_position" {
            val created = createJob().body()

            listOf(TEST_TOKEN, TEST_TOKEN_WITHOUT_PERMISSION).forEach { token ->
                status { createJob(token = token) } shouldBe HttpStatus.FORBIDDEN
                status { startJob(created.id, token = token) } shouldBe HttpStatus.FORBIDDEN
                status { readJob(created.id, token = token) } shouldBe HttpStatus.FORBIDDEN
                status { findJobs(token) } shouldBe HttpStatus.FORBIDDEN
            }
            findJobs(TEST_FINAL_POSITION_TOKEN).body() shouldContain created.id
        }
    }
}
