package io.smileinspector.workflowjobs.service

import io.micronaut.context.annotation.Property
import io.smileinspector.workflowjobs.auth.context.UserSecurityContext
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.modelpreparation.CreateModelPreparationRequestDto
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.model.META_STEPS
import io.smileinspector.workflowjobs.model.META_STOP_AFTER
import io.smileinspector.workflowjobs.model.WORKER_JOB_TYPE_MODEL_PREPARATION
import io.smileinspector.workflowjobs.model.WorkerPayload
import io.smileinspector.workflowjobs.model.WorkflowStep
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException

@Singleton
open class ModelPreparationJobService(
    private val workflowJobService: WorkflowJobService,
    private val cmsCaseService: CmsCaseService,
    private val serviceTokenIssuer: ServiceTokenIssuer,
    private val userSecurityContext: UserSecurityContext,
    @param:Property(name = "cloud-si.lambda-name") private val functionName: String,
    @param:Property(name = "cloud-si.token-ttl-seconds") private val tokenTtlSeconds: Long
) {

    open suspend fun create(
        accountUid: String,
        userUid: String,
        bearerToken: String,
        request: CreateModelPreparationRequestDto
    ): JobCreatedResponseDto {
        val steps = request.steps?.let(::orderedSteps)
        val stopAfter = request.stopAfter ?: steps?.last() ?: WorkflowStep.MatchTeeth
        require(steps == null || stopAfter in steps) { "stopAfter $stopAfter is not one of steps" }
        // The job has no files, so nothing else asks CMS whether the caller may use the case
        cmsCaseService.caseOf(request.caseCode, bearerToken)

        val created = workflowJobService.create(
            WorkflowJob.create(
                accountUid = accountUid,
                userUid = userUid,
                jobType = JobType.MODEL_PREPARATION,
                referenceId = request.referenceId
            ),
            request.caseCode,
            emptyList(),
            bearerToken
        )

        try {
            start(accountUid, created.id, request, steps, stopAfter)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            // No start endpoint can retry it, so it must not sit in Created until the timeout
            runCatching {
                workflowJobService.fail(
                    workflowJobService.requireJob(created.id, JobType.MODEL_PREPARATION),
                    "The job could not be started"
                )
            }
            throw exception
        }
        return created.copy(status = JobStatus.STARTED.value)
    }

    private suspend fun start(
        accountUid: String,
        jobUid: String,
        request: CreateModelPreparationRequestDto,
        steps: List<WorkflowStep>?,
        stopAfter: WorkflowStep
    ) {
        workflowJobService.startJob(accountUid, jobUid, JobType.MODEL_PREPARATION, request) { job, _ ->
            workflowJobService.lambdaDispatch(
                functionName = functionName,
                payload = WorkerPayload(
                    jobUid = job.uid,
                    caseId = job.caseCode,
                    jobType = WORKER_JOB_TYPE_MODEL_PREPARATION,
                    callbackUrl = workflowJobService.callbackUrl(job),
                    outputPresignedUrlsUrl = workflowJobService.outputUrlsEndpoint(job),
                    // SmileInspector finds the scans in the case by itself
                    inputFiles = emptyList(),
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
