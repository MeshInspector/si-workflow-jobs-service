package io.smileinspector.workflowjobs.model

import com.fasterxml.jackson.annotation.JsonInclude
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.config.naming.SnakeCaseStrategy

const val WORKER_JOB_TYPE_SEGMENTATION = "segmentation"
const val WORKER_JOB_TYPE_ARTICULATION = "articulation"
const val WORKER_JOB_TYPE_MODEL_PREPARATION = "model-preparation"
const val WORKER_JOB_TYPE_FINAL_POSITION = "final_position"

@Serdeable(naming = SnakeCaseStrategy::class)
@JsonInclude(JsonInclude.Include.NON_NULL)
data class WorkerPayload(
    val jobUid: String,
    val caseId: String? = null,
    val jobType: String,
    val callbackUrl: String,
    val outputPresignedUrlsUrl: String,
    val inputFiles: List<WorkerInputFile>,
    val models: Map<String, WorkerModelRef>,
    /** The caller's `metadata`, passed to the worker's task.json; null if the caller sent none */
    val metadata: Map<String, Any?>? = null,
    val serviceToken: String? = null,
    val lockedTeeth: List<Int>? = null,
    val stopAfter: WorkflowStep? = null,
    val steps: List<WorkflowStep>? = null
)

@Serdeable(naming = SnakeCaseStrategy::class)
@JsonInclude(JsonInclude.Include.NON_NULL)
data class WorkerInputFile(
    val downloadUrl: String,
    val role: String? = null,
    val occlusalDirection: List<Double>? = null,
    val path: String? = null
)

@Serdeable(naming = SnakeCaseStrategy::class)
data class WorkerModelRef(
    val modelId: String,
    val functionName: String
)

fun RegisteredModel.workerRef() = WorkerModelRef(modelId, lambdaFunctionName)
