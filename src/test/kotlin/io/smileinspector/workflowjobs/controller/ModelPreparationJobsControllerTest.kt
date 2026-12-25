package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.mockk.coEvery
import io.mockk.coVerify
import io.smileinspector.workflowjobs.auth.apikey.INTERNAL_API_KEY_HEADER
import io.smileinspector.workflowjobs.auth.permission.Permission
import io.smileinspector.workflowjobs.client.CmsApiClient
import io.smileinspector.workflowjobs.client.dto.MeteredActionRequestDto
import io.smileinspector.workflowjobs.dto.JobCallbackDto
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.modelpreparation.CreateModelPreparationRequestDto
import io.smileinspector.workflowjobs.dto.modelpreparation.StartModelPreparationRequestDto
import io.smileinspector.workflowjobs.mock.TEST_ARTICULATION_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_INTERNAL_API_KEY
import io.smileinspector.workflowjobs.mock.TEST_MODEL_PREPARATION_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_SERVICE_BEARER
import io.smileinspector.workflowjobs.mock.TEST_WORKER_TOKEN
import io.smileinspector.workflowjobs.mock.resetToDefaults
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.META_STEPS
import io.smileinspector.workflowjobs.model.META_STOP_AFTER
import io.smileinspector.workflowjobs.model.WorkflowStep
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

    private fun createJob(caseCode: String, token: String = TEST_MODEL_PREPARATION_TOKEN) =
        client.toBlocking().exchange(
            HttpRequest.POST("/v1/model-preparation", CreateModelPreparationRequestDto(caseCode)).bearerAuth(token),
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
        "creates a job of the case alone, with nothing to upload" {
            createJob("MP-CREATE").files shouldBe emptyList()
        }

        "refuses a job on a case the caller cannot open" {
            coEvery { cmsApiClient.getCase(any(), "MP-FOREIGN") } returns null
            try {
                shouldThrow<HttpClientResponseException> { createJob("MP-FOREIGN") }
                    .status shouldBe HttpStatus.BAD_REQUEST
            } finally {
                cmsApiClient.resetToDefaults()
            }
        }

        "hands the case, the metadata and a worker token with all the caller's permissions to cloud-smileinspector" {
            val created = createJob("MP-START")
            startJob(created.id, StartModelPreparationRequestDto(mapOf("caseName" to "demo")))

            val payload = lastPayload()
            payload["job_type"] shouldBe "model-preparation"
            payload["service_token"] shouldBe TEST_WORKER_TOKEN
            payload["metadata"] shouldBe mapOf("caseName" to "demo")
            payload["stop_after"] shouldBe "MatchTeeth"
            payload["case_id"] shouldBe "MP-START"
            payload["input_files"] shouldBe emptyList<Any>()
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

        "runs up to the step the caller names and records it in meta" {
            val created = createJob("MP-STOP-AFTER")
            startJob(created.id, StartModelPreparationRequestDto(stopAfter = WorkflowStep.FinalPos))

            lastPayload()["stop_after"] shouldBe "FinalPos"
            workflowJobRepository.findOneByUid(created.id).shouldNotBeNull().meta[META_STOP_AFTER] shouldBe "FinalPos"
        }

        "runs only the steps the caller names, in the order of a run, up to the last of them" {
            val created = createJob("MP-STEPS")
            startJob(
                created.id,
                StartModelPreparationRequestDto(steps = listOf(WorkflowStep.FinalPos, WorkflowStep.Segmentation))
            )

            val payload = lastPayload()
            payload["steps"] shouldBe listOf("Segmentation", "FinalPos")
            payload["stop_after"] shouldBe "FinalPos"
            val meta = workflowJobRepository.findOneByUid(created.id).shouldNotBeNull().meta
            meta[META_STEPS] shouldBe "Segmentation,FinalPos"
            meta[META_STOP_AFTER] shouldBe "FinalPos"
        }

        "stops at stopAfter when it is one of the steps" {
            val created = createJob("MP-STEPS-STOP")
            startJob(
                created.id,
                StartModelPreparationRequestDto(
                    stopAfter = WorkflowStep.MatchTeeth,
                    steps = listOf(WorkflowStep.Segmentation, WorkflowStep.MatchTeeth, WorkflowStep.FinalPos)
                )
            )

            lastPayload()["stop_after"] shouldBe "MatchTeeth"
        }

        "leaves steps out of the worker's event when the caller names none" {
            val created = createJob("MP-NO-STEPS")
            startJob(created.id, StartModelPreparationRequestDto(stopAfter = WorkflowStep.FinalPos))

            lastPayload().containsKey("steps") shouldBe false
        }

        listOf(
            """{"stopAfter":"Export"}""" to "but was 'Export'",
            """{"steps":["Segmentation","Export"]}""" to "but was 'Export'",
            """{"steps":[]}""" to "steps must name at least one step",
            """{"steps":[null,"MatchTeeth"]}""" to "steps must not hold null",
            """{"steps":["MatchTeeth","MatchTeeth"]}""" to "steps must not repeat a step",
            """{"stopAfter":"FinalPos","steps":["Segmentation","MatchTeeth"]}""" to "stopAfter FinalPos is not one of steps"
        ).forEachIndexed { index, (body, message) ->
            "refuses $body with 400 and leaves the job Created" {
                val created = createJob("MP-BAD-$index")

                val error = shouldThrow<HttpClientResponseException> {
                    client.toBlocking().exchange(
                        HttpRequest.POST("/v1/model-preparation/${created.id}/start", body)
                            .contentType(MediaType.APPLICATION_JSON_TYPE)
                            .bearerAuth(TEST_MODEL_PREPARATION_TOKEN),
                        String::class.java
                    )
                }

                error.status shouldBe HttpStatus.BAD_REQUEST
                error.response.getBody(String::class.java).orElse("") shouldContain message
                workflowJobRepository.findOneByUid(created.id).shouldNotBeNull().status shouldBe JobStatus.CREATED
                coVerify(exactly = 0) { lambdaInvoker.invokeAsync(any(), match { it.contains(created.id) }) }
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
