package io.smileinspector.workflowjobs.model

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.micronaut.context.env.Environment
import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.workflowjobs.dto.articulation.StartArticulationRequestDto

private const val JOB_UID = "01234567-89ab-7def-8123-456789abcdef"
private const val BASE = "https://api.dev.example.com/v1"

@MicronautTest(transactional = false, environments = [Environment.TEST])
class WorkerPayloadTest(private val objectMapper: ObjectMapper) : StringSpec() {

    private fun payload(
        jobType: String,
        route: String,
        inputFiles: List<WorkerInputFile>,
        models: Map<String, WorkerModelRef>,
        metadata: Map<String, Any?>? = null
    ) = WorkerPayload(
        jobUid = JOB_UID,
        jobType = jobType,
        callbackUrl = "$BASE/$route/$JOB_UID/callback",
        outputPresignedUrlsUrl = "$BASE/$route/$JOB_UID/output/presigned-urls",
        inputFiles = inputFiles,
        models = models,
        metadata = metadata
    )

    private fun modelRef(modelId: String) =
        WorkerModelRef(modelId, "ml-ios-segmentation-dev-$modelId-lambda")

    init {
        "serialises with the snake_case names the geom Lambda expects" {
            val json = objectMapper.writeValueAsString(
                payload(
                    jobType = WORKER_JOB_TYPE_SEGMENTATION,
                    route = "segmentation",
                    inputFiles = listOf(WorkerInputFile("https://s3/get")),
                    models = mapOf(
                        "occlusal" to modelRef("stage1_occlusal_model_v2"),
                        "cylindrical" to modelRef("stage2_cylindrical_model_v2")
                    )
                )
            )

            listOf(
                """"job_uid":"$JOB_UID"""",
                """"job_type":"segmentation"""",
                "callback_url",
                "output_presigned_urls_url",
                "input_files",
                "download_url",
                "model_id",
                "function_name",
                "occlusal",
                "cylindrical",
                "ml-ios-segmentation-dev-stage1_occlusal_model_v2-lambda"
            ).forEach { json shouldContain it }

            json shouldNotContain "jobUid"
            json shouldNotContain "outputPresignedUrlsUrl"
        }

        "leaves role and occlusal_direction off an input that has neither" {
            val json = objectMapper.writeValueAsString(
                payload(
                    jobType = WORKER_JOB_TYPE_SEGMENTATION,
                    route = "segmentation",
                    inputFiles = listOf(WorkerInputFile("https://s3/get")),
                    models = emptyMap()
                )
            )

            json shouldNotContain "role"
            json shouldNotContain "occlusal_direction"
            json shouldNotContain "metadata"
        }

        "carries the caller's metadata as one object, nested values included" {
            val json = objectMapper.writeValueAsString(
                payload(
                    jobType = WORKER_JOB_TYPE_ARTICULATION,
                    route = "articulation",
                    inputFiles = listOf(WorkerInputFile("https://s3/upper", "upper")),
                    models = emptyMap(),
                    metadata = mapOf(
                        "postprocess" to true,
                        "canvas" to mapOf("widthPx" to 640, "depthMm" to listOf(-3.0, 12.5))
                    )
                )
            )

            json shouldContain """"metadata":{"""
            json shouldContain """"postprocess":true"""
            json shouldContain """"canvas":{"widthPx":640,"depthMm":[-3.0,12.5]}"""
        }

        // Start body in, worker payload out. Numbers may change form (`1.10` -> `1.1`), nulls stay.
        "writes metadata the way it was read from the start body" {
            val body = objectMapper.readValue(
                """{"metadata":{"caseName":"c","postprocess":null,"n":640,"f":1.10,""" +
                    """"big":9007199254740993,"nested":{"a":[1,null]},"empty":{}}}""",
                StartArticulationRequestDto::class.java
            )

            val json = objectMapper.writeValueAsString(
                payload(
                    jobType = WORKER_JOB_TYPE_ARTICULATION,
                    route = "articulation",
                    inputFiles = listOf(WorkerInputFile("https://s3/upper", "upper")),
                    models = emptyMap(),
                    metadata = body.metadata
                )
            )

            json shouldContain """"metadata":{"caseName":"c","postprocess":null,"n":640,"f":1.1,""" +
                """"big":9007199254740993,"nested":{"a":[1,null]},"empty":{}}"""
        }

        "sends locked_teeth only when a final position start named them" {
            val base = payload(
                jobType = WORKER_JOB_TYPE_FINAL_POSITION,
                route = "final-position",
                inputFiles = listOf(WorkerInputFile("https://s3/zip")),
                models = emptyMap()
            )

            objectMapper.writeValueAsString(base) shouldNotContain "locked_teeth"
            objectMapper.writeValueAsString(base.copy(lockedTeeth = listOf(4, 18))) shouldContain
                """"locked_teeth":[4,18]"""
        }

        "keeps each articulation input with its jaw and its direction" {
            val json = objectMapper.writeValueAsString(
                payload(
                    jobType = WORKER_JOB_TYPE_ARTICULATION,
                    route = "articulation",
                    inputFiles = listOf(
                        WorkerInputFile("https://s3/upper", "upper", listOf(0.0, 0.0, -1.0)),
                        WorkerInputFile("https://s3/lower", "lower")
                    ),
                    models = mapOf("articulation" to modelRef("articulation_model_v1"))
                )
            )

            json shouldContain """"job_type":"articulation""""
            json shouldContain """"role":"upper""""
            json shouldContain """"occlusal_direction":[0.0,0.0,-1.0]"""
            json shouldNotContain "input_files_download_urls"
        }
    }
}
