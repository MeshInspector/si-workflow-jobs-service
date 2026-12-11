package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.mockk.coVerify
import io.smileinspector.workflowjobs.auth.apikey.INTERNAL_API_KEY_HEADER
import io.smileinspector.workflowjobs.auth.permission.Permission
import io.smileinspector.workflowjobs.client.CmsApiClient
import io.smileinspector.workflowjobs.client.dto.MeteredActionRequestDto
import io.smileinspector.workflowjobs.dto.JobCallbackDto
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.articulation.CreateArticulationRequestDto
import io.smileinspector.workflowjobs.dto.articulation.ROLE_LOWER
import io.smileinspector.workflowjobs.dto.articulation.ROLE_UPPER
import io.smileinspector.workflowjobs.dto.modelpreparation.StartModelPreparationRequestDto
import io.smileinspector.workflowjobs.mock.TEST_ARTICULATION_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_INTERNAL_API_KEY
import io.smileinspector.workflowjobs.mock.TEST_MODEL_PREPARATION_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_SERVICE_BEARER
import io.smileinspector.workflowjobs.mock.TEST_WORKER_TOKEN
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import io.smileinspector.workflowjobs.service.LambdaInvoker
import io.smileinspector.workflowjobs.service.ServiceTokenIssuer
import io.smileinspector.workflowjobs.service.WorkflowJobService

@MicronautTest(transactional = false, environments = [Environment.TEST])
class ModelPreparationJobsControllerTest(
    @param:Client("/") val client: HttpClient,
    private val workflowJobRepository: WorkflowJobRepository,
    private val lambdaInvoker: LambdaInvoker,
    private val cmsApiClient: CmsApiClient,
    private val serviceTokenIssuer: ServiceTokenIssuer,
    private val workflowJobService: WorkflowJobService,
    private val objectMapper: ObjectMapper
) : StringSpec() {

    private fun request(caseCode: String) = CreateArticulationRequestDto(
        caseCode = caseCode,
        files = listOf(
            CreateArticulationRequestDto.FileDto(path = "scans/upper.stl", role = ROLE_UPPER),
            CreateArticulationRequestDto.FileDto(path = "scans/lower.stl", role = ROLE_LOWER)
        )
    )

    private fun createJob(caseCode: String, token: String = TEST_MODEL_PREPARATION_TOKEN) =
        client.toBlocking().exchange(
            HttpRequest.POST("/v1/model-preparation", request(caseCode)).bearerAuth(token),
            JobCreatedResponseDto::class.java
        ).body()

    private fun startJob(jobId: String, body: StartModelPreparationRequestDto = StartModelPreparationRequestDto()) =
        client.toBlocking().exchange(
            HttpRequest.POST("/v1/model-preparation/$jobId/start", body).bearerAuth(TEST_MODEL_PREPARATION_TOKEN),
            String::class.java
        )

    private fun callback(jobId: String) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/model-preparation/$jobId/callback", JobCallbackDto("Completed"))
            .header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
        Unit::class.java
    )

    @Suppress("UNCHECKED_CAST")
    private fun lastPayload(): Map<String, Any?> {
        val dispatched = mutableListOf<String>()
        coVerify { lambdaInvoker.invokeAsync("cloud-example-site", capture(dispatched)) }
        return objectMapper.readValue(dispatched.last(), Map::class.java) as Map<String, Any?>
    }

    init {
        "hands the scans, the metadata and a worker token with all the caller's permissions to cloud-smileinspector" {
            val created = createJob("MP-START")
            startJob(created.id, StartModelPreparationRequestDto(mapOf("caseName" to "demo")))

            val payload = lastPayload()
            payload["job_type"] shouldBe "model-preparation"
            payload["service_token"] shouldBe TEST_WORKER_TOKEN
            payload["metadata"] shouldBe mapOf("caseName" to "demo")
            val inputs = (payload["input_files"] as List<*>).map { it as Map<*, *> }
            inputs.map { it["role"] to it["path"] } shouldBe
                listOf(ROLE_UPPER to "scans/upper.stl", ROLE_LOWER to "scans/lower.stl")
            coVerify {
                serviceTokenIssuer.tokenFor(
                    match { it.uid == created.id },
                    match {
                        it.toSet() == setOf(
                            Permission.ALLOW_MODEL_PREPARATION,
                            Permission.ALLOW_AI_SEGMENTATION,
                            Permission.CMS_CASES_READ,
                            Permission.CMS_CASES_WRITE
                        )
                    },
                    1800
                )
            }
        }

        "charges a completed job as the MODEL_PREPARATION metered action" {
            val created = createJob("MP-CHARGE")
            startJob(created.id)
            callback(created.id)

            workflowJobService.charge(workflowJobRepository.findOneByUid(created.id).shouldNotBeNull())

            coVerify(exactly = 1) {
                cmsApiClient.performMeteredAction(
                    TEST_SERVICE_BEARER,
                    "MP-CHARGE",
                    MeteredActionRequestDto("MODEL_PREPARATION", "MODEL_PREPARATION:${created.id}")
                )
            }
        }

        "refuses a caller without allow_model_preparation" {
            shouldThrow<HttpClientResponseException> { createJob("MP-DENIED", TEST_ARTICULATION_TOKEN) }
                .status shouldBe HttpStatus.FORBIDDEN
        }
    }
}
