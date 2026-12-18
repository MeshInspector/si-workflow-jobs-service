package io.smileinspector.workflowjobs.service

import io.micronaut.context.annotation.Property
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.finalposition.CreateFinalPositionRequestDto
import io.smileinspector.workflowjobs.dto.finalposition.StartFinalPositionRequestDto
import io.smileinspector.workflowjobs.entity.JobFile
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.model.JobFileKind
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.model.META_FINAL_POSITION_MODEL_ID
import io.smileinspector.workflowjobs.model.MODEL_TYPE_FINAL_POSITION
import io.smileinspector.workflowjobs.model.WORKER_JOB_TYPE_FINAL_POSITION
import io.smileinspector.workflowjobs.model.WorkerInputFile
import io.smileinspector.workflowjobs.model.WorkerPayload
import io.smileinspector.workflowjobs.model.workerRef
import jakarta.inject.Singleton

@Singleton
open class FinalPositionJobService(
    private val workflowJobService: WorkflowJobService,
    private val modelResolver: ModelResolver,
    @param:Property(name = "ml.final-position-worker-lambda-name") private val workerFunctionName: String
) {

    open suspend fun create(
        accountUid: String,
        userUid: String,
        bearerToken: String,
        request: CreateFinalPositionRequestDto
    ): JobCreatedResponseDto {
        val job = WorkflowJob.create(
            accountUid = accountUid,
            userUid = userUid,
            jobType = JobType.FINAL_POSITION,
            referenceId = request.referenceId
        )
        val file = request.files.single()
        val path = file.path ?: workflowJobService.uploadedInputPath(job, file.name!!)
        val zip = JobFile.create(job.uid, accountUid, JobFileKind.INPUT, path = path, referenceId = file.referenceId)

        return workflowJobService.create(job, request.caseCode, listOf(zip), bearerToken)
    }

    open suspend fun start(accountUid: String, jobUid: String, request: StartFinalPositionRequestDto) {
        workflowJobService.startJob(accountUid, jobUid, JobType.FINAL_POSITION, request) { job, inputs ->
            val model = modelResolver.resolve(request.modelId, MODEL_TYPE_FINAL_POSITION)
            val urls = workflowJobService.inputUrls(job, inputs)

            workflowJobService.lambdaDispatch(
                functionName = workerFunctionName,
                payload = WorkerPayload(
                    jobUid = job.uid,
                    caseId = job.caseCode,
                    jobType = WORKER_JOB_TYPE_FINAL_POSITION,
                    callbackUrl = workflowJobService.callbackUrl(job),
                    outputPresignedUrlsUrl = workflowJobService.outputUrlsEndpoint(job),
                    inputFiles = inputs.map { WorkerInputFile(downloadUrl = urls.getValue(it.path), path = it.path) },
                    models = mapOf(MODEL_TYPE_FINAL_POSITION to model.workerRef()),
                    metadata = request.metadata,
                    lockedTeeth = request.lockedTeeth
                ),
                meta = mapOf(META_FINAL_POSITION_MODEL_ID to model.modelId)
            )
        }
    }
}
