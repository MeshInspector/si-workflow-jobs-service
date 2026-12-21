package io.smileinspector.workflowjobs.service

import io.micronaut.context.annotation.Property
import io.smileinspector.workflowjobs.auth.context.UserSecurityContext
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.articulation.CreateArticulationRequestDto
import io.smileinspector.workflowjobs.dto.modelpreparation.StartModelPreparationRequestDto
import io.smileinspector.workflowjobs.entity.JobFile
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.model.JobFileKind
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.model.META_STEPS
import io.smileinspector.workflowjobs.model.META_STOP_AFTER
import io.smileinspector.workflowjobs.model.WORKER_JOB_TYPE_MODEL_PREPARATION
import io.smileinspector.workflowjobs.model.WorkerInputFile
import io.smileinspector.workflowjobs.model.WorkerPayload
import io.smileinspector.workflowjobs.model.WorkflowStep
import jakarta.inject.Singleton

@Singleton
open class ModelPreparationJobService(
    private val workflowJobService: WorkflowJobService,
    private val serviceTokenIssuer: ServiceTokenIssuer,
    private val userSecurityContext: UserSecurityContext,
    @param:Property(name = "cloud-si.lambda-name") private val functionName: String,
    @param:Property(name = "cloud-si.token-ttl-seconds") private val tokenTtlSeconds: Long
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
            jobType = JobType.MODEL_PREPARATION,
            referenceId = request.referenceId
        )
        val files = request.files.map { requested ->
            JobFile.create(
                jobUid = job.uid,
                accountUid = accountUid,
                kind = JobFileKind.INPUT,
                path = requested.path ?: workflowJobService.uploadedInputPath(job, requested.name!!),
                referenceId = requested.referenceId,
                role = requested.role.lowercase()
            )
        }

        return workflowJobService.create(job, request.caseCode, files, bearerToken)
    }

    open suspend fun start(accountUid: String, jobUid: String, request: StartModelPreparationRequestDto) {
        val steps = request.steps?.let(::orderedSteps)
        val stopAfter = request.stopAfter ?: steps?.last() ?: WorkflowStep.MatchTeeth
        require(steps == null || stopAfter in steps) { "stopAfter $stopAfter is not one of steps" }

        workflowJobService.startJob(accountUid, jobUid, JobType.MODEL_PREPARATION, request) { job, inputs ->
            val urls = workflowJobService.inputUrls(job, inputs)

            workflowJobService.lambdaDispatch(
                functionName = functionName,
                payload = WorkerPayload(
                    jobUid = job.uid,
                    caseId = job.caseCode,
                    jobType = WORKER_JOB_TYPE_MODEL_PREPARATION,
                    callbackUrl = workflowJobService.callbackUrl(job),
                    outputPresignedUrlsUrl = workflowJobService.outputUrlsEndpoint(job),
                    inputFiles = inputs.map {
                        WorkerInputFile(role = it.role, downloadUrl = urls.getValue(it.path), path = it.path)
                    },
                    models = emptyMap(),
                    metadata = request.metadata,
                    // SmileInspector opens its workflow steps by the user's permissions (workflow_*): it gets them all
                    serviceToken = serviceTokenIssuer.tokenFor(job, userSecurityContext.permissions(), tokenTtlSeconds),
                    stopAfter = stopAfter,
                    steps = steps
                ),
                meta = listOfNotNull(
                    META_STOP_AFTER to stopAfter.name,
                    steps?.let { META_STEPS to it.joinToString(",") }
                ).toMap()
            )
        }
    }

    private fun orderedSteps(steps: List<WorkflowStep>): List<WorkflowStep> {
        require(steps.isNotEmpty()) { "steps must name at least one step" }
        // JSON null gets past the non-null type
        require(steps.filterNotNull().size == steps.size) { "steps must not hold null" }
        require(steps.size == steps.toSet().size) { "steps must not repeat a step" }
        return steps.sorted()
    }
}
