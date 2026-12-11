package io.smileinspector.workflowjobs.service

import io.micronaut.context.annotation.Property
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.segmentation.CreateSegmentationRequestDto
import io.smileinspector.workflowjobs.dto.segmentation.StartSegmentationRequestDto
import io.smileinspector.workflowjobs.entity.JobFile
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.model.JobFileKind
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.model.META_CYLINDRICAL_MODEL_ID
import io.smileinspector.workflowjobs.model.META_OCCLUSAL_MODEL_ID
import io.smileinspector.workflowjobs.model.MODEL_TYPE_CYLINDRICAL
import io.smileinspector.workflowjobs.model.MODEL_TYPE_OCCLUSAL
import io.smileinspector.workflowjobs.model.WORKER_JOB_TYPE_SEGMENTATION
import io.smileinspector.workflowjobs.model.WorkerInputFile
import io.smileinspector.workflowjobs.model.WorkerPayload
import io.smileinspector.workflowjobs.model.workerRef
import jakarta.inject.Singleton

@Singleton
open class SegmentationJobService(
    private val workflowJobService: WorkflowJobService,
    private val modelResolver: ModelResolver,
    @param:Property(name = "ml.geom-lambda-name") private val geomFunctionName: String
) {

    open suspend fun create(
        accountUid: String,
        userUid: String,
        bearerToken: String,
        request: CreateSegmentationRequestDto
    ): JobCreatedResponseDto {
        val job = WorkflowJob.create(
            accountUid = accountUid,
            userUid = userUid,
            jobType = JobType.SEGMENTATION,
            referenceId = request.referenceId
        )
        val files = request.files.map { requested ->
            JobFile.create(
                jobUid = job.uid,
                accountUid = accountUid,
                kind = JobFileKind.INPUT,
                path = requested.path ?: workflowJobService.uploadedInputPath(job, requested.name!!),
                referenceId = requested.referenceId,
                role = requested.role?.lowercase(),
                occlusalDirection = requested.occlusalDirection
            )
        }

        return workflowJobService.create(job, request.caseCode, files, bearerToken)
    }

    open suspend fun start(accountUid: String, jobUid: String, request: StartSegmentationRequestDto) {
        workflowJobService.startJob(accountUid, jobUid, JobType.SEGMENTATION, request) { job, inputs ->
            val occlusal = modelResolver.resolve(request.occlusalModelId, MODEL_TYPE_OCCLUSAL)
            val cylindrical = modelResolver.resolve(request.cylindricalModelId, MODEL_TYPE_CYLINDRICAL)

            val urls = workflowJobService.inputUrls(job, inputs)

            workflowJobService.lambdaDispatch(
                functionName = geomFunctionName,
                payload = WorkerPayload(
                    jobUid = job.uid,
                    caseId = job.caseCode,
                    jobType = WORKER_JOB_TYPE_SEGMENTATION,
                    callbackUrl = workflowJobService.callbackUrl(job),
                    outputPresignedUrlsUrl = workflowJobService.outputUrlsEndpoint(job),
                    inputFiles = inputs.map {
                        WorkerInputFile(
                            downloadUrl = urls.getValue(it.path),
                            role = it.role,
                            occlusalDirection = it.occlusalDirection
                        )
                    },
                    models = mapOf(
                        MODEL_TYPE_OCCLUSAL to occlusal.workerRef(),
                        MODEL_TYPE_CYLINDRICAL to cylindrical.workerRef()
                    ),
                    metadata = request.metadata
                ),
                meta = mapOf(
                    META_OCCLUSAL_MODEL_ID to occlusal.modelId,
                    META_CYLINDRICAL_MODEL_ID to cylindrical.modelId
                )
            )
        }
    }
}
