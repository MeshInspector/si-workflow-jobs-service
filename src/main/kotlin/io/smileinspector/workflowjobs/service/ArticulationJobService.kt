package io.smileinspector.workflowjobs.service

import io.micronaut.context.annotation.Property
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.articulation.CreateArticulationRequestDto
import io.smileinspector.workflowjobs.dto.articulation.ROLE_LOWER
import io.smileinspector.workflowjobs.dto.articulation.ROLE_UPPER
import io.smileinspector.workflowjobs.dto.articulation.StartArticulationRequestDto
import io.smileinspector.workflowjobs.entity.JobFile
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.model.JobFileKind
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.model.META_ARTICULATION_MODEL_ID
import io.smileinspector.workflowjobs.model.META_OCCLUSAL_MODEL_ID
import io.smileinspector.workflowjobs.model.MODEL_TYPE_ARTICULATION
import io.smileinspector.workflowjobs.model.MODEL_TYPE_OCCLUSAL
import io.smileinspector.workflowjobs.model.WORKER_JOB_TYPE_ARTICULATION
import io.smileinspector.workflowjobs.model.WorkerInputFile
import io.smileinspector.workflowjobs.model.WorkerPayload
import io.smileinspector.workflowjobs.model.workerRef
import jakarta.inject.Singleton

@Singleton
open class ArticulationJobService(
    private val workflowJobService: WorkflowJobService,
    private val modelResolver: ModelResolver,
    @param:Property(name = "ml.geom-lambda-name") private val geomFunctionName: String
) {

    open suspend fun create(
        accountUid: String,
        userUid: String,
        bearerToken: String,
        request: CreateArticulationRequestDto
    ): JobCreatedResponseDto {
        val job = WorkflowJob.create(
            accountUid = accountUid,
            userUid = userUid,
            jobType = JobType.ARTICULATION,
            referenceId = request.referenceId
        )
        val files = request.files.map { requested ->
            JobFile.create(
                jobUid = job.uid,
                accountUid = accountUid,
                kind = JobFileKind.INPUT,
                path = requested.path ?: workflowJobService.uploadedInputPath(job, requested.name!!),
                referenceId = requested.referenceId,
                role = requested.role.lowercase(),
                occlusalDirection = requested.occlusalDirection
            )
        }

        return workflowJobService.create(job, request.caseCode, files, bearerToken)
    }

    open suspend fun start(accountUid: String, jobUid: String, request: StartArticulationRequestDto) {
        workflowJobService.startJob(accountUid, jobUid, JobType.ARTICULATION, request) { job, inputs ->
            val occlusal = modelResolver.resolve(request.occlusalModelId, MODEL_TYPE_OCCLUSAL)
            val articulation = modelResolver.resolveOptional(request.articulationModelId, MODEL_TYPE_ARTICULATION)
            val scans = inputs.associateBy { it.jawRole() }
            val urls = workflowJobService.inputUrls(job, inputs)

            workflowJobService.lambdaDispatch(
                functionName = geomFunctionName,
                payload = WorkerPayload(
                    jobUid = job.uid,
                    caseId = job.caseCode,
                    jobType = WORKER_JOB_TYPE_ARTICULATION,
                    callbackUrl = workflowJobService.callbackUrl(job),
                    outputPresignedUrlsUrl = workflowJobService.outputUrlsEndpoint(job),
                    inputFiles = scans.map { (role, scan) ->
                        WorkerInputFile(
                            role = role,
                            downloadUrl = urls.getValue(scan.path),
                            occlusalDirection = scan.occlusalDirection
                        )
                    },
                    models = buildMap {
                        put(MODEL_TYPE_OCCLUSAL, occlusal.workerRef())
                        articulation?.let {
                            put(MODEL_TYPE_ARTICULATION, it.workerRef())
                        }
                    },
                    metadata = request.metadata
                ),
                meta = buildMap {
                    put(META_OCCLUSAL_MODEL_ID, occlusal.modelId)
                    articulation?.let { put(META_ARTICULATION_MODEL_ID, it.modelId) }
                }
            )
        }
    }

    private fun JobFile.jawRole(): String =
        checkNotNull(role?.lowercase()?.takeIf { it == ROLE_UPPER || it == ROLE_LOWER }) {
            "Input file $path of job $jobUid carries no jaw role, it cannot be articulated"
        }
}
