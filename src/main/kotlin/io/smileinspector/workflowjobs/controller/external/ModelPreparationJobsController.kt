package io.smileinspector.workflowjobs.controller.external

import io.micronaut.core.annotation.Nullable
import io.micronaut.http.HttpHeaders
import io.micronaut.http.HttpResponse
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Header
import io.micronaut.http.annotation.PathVariable
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.QueryValue
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.smileinspector.workflowjobs.auth.annotation.PermissionsAllowed
import io.smileinspector.workflowjobs.auth.context.UserSecurityContext
import io.smileinspector.workflowjobs.auth.permission.Permission
import io.smileinspector.workflowjobs.controller.createJob
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.JobResponseDto
import io.smileinspector.workflowjobs.dto.modelpreparation.CreateModelPreparationRequestDto
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.service.AccessControlService
import io.smileinspector.workflowjobs.service.IDEMPOTENCY_KEY_HEADER
import io.smileinspector.workflowjobs.service.IdempotencyService
import io.smileinspector.workflowjobs.service.ModelPreparationJobService
import io.smileinspector.workflowjobs.service.WorkflowJobService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid

@Controller("/v1/model-preparation")
@OpenAPIGroup("public", "private")
@PermissionsAllowed(Permission.ALLOW_MODEL_PREPARATION, Permission.ROOT_ADMIN)
@Tag(name = "Model Preparation Jobs")
open class ModelPreparationJobsController(
    private val modelPreparationJobService: ModelPreparationJobService,
    private val workflowJobService: WorkflowJobService,
    private val accessControlService: AccessControlService,
    private val idempotencyService: IdempotencyService,
    private val userSecurityContext: UserSecurityContext
) {

    @Post
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Create and start a model preparation job",
        description = "Creates a job for a case, which holds the jaw scans, and starts it at once: the answer is " +
            "201 with the job id and status Started, and everything that follows comes from " +
            "`GET /v1/model-preparation/{id}`. SmileInspector finds the scans in the case and runs the workflow " +
            "steps on it, and the case is charged the MODEL_PREPARATION metered action once the job completes. " +
            "Send an `Idempotency-Key`: a retry is then answered with the same job instead of a second one."
    )
    open suspend fun createJob(
        @Header(IDEMPOTENCY_KEY_HEADER) @Nullable idempotencyKey: String?,
        @Body @Valid request: CreateModelPreparationRequestDto,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<JobCreatedResponseDto> {
        val userUid = userSecurityContext.getCurrentUserUid().toString()
        accessControlService.requireCasePermissions()

        return idempotencyService.createJob(userUid, JobType.MODEL_PREPARATION, idempotencyKey, request) {
            val accountUid = accessControlService.accountForCase(request.caseCode, bearerToken)
            modelPreparationJobService.create(accountUid, userUid, bearerToken, request)
        }
    }

    @Get
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Find the jobs of a case",
        description = "Lists the case's jobs of this type, newest first, optionally only those in one `status`. " +
            "Entries carry no files: read a job with `GET /v1/model-preparation/{id}` for them."
    )
    open suspend fun findJobs(
        @QueryValue caseCode: String,
        @QueryValue @Nullable status: String?,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<List<JobResponseDto>> {
        val accountUid = accessControlService.accountForCase(caseCode, bearerToken)
        return HttpResponse.ok(workflowJobService.findJobs(accountUid, caseCode, JobType.MODEL_PREPARATION, status))
    }

    @Get("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Read a model preparation job",
        description = "Returns the job: its status and, once it reaches Completed, one `output` entry per result " +
            "file in the case under `model-preparation/{id}/result/`, with a download URL: the prepared case " +
            "`.zip`, its `.otps` preview and `output.json`. This is the endpoint a client polls."
    )
    open suspend fun getJob(
        @PathVariable id: String,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<JobResponseDto> {
        val accountUid = accessControlService.accountForJob(id, JobType.MODEL_PREPARATION)
        return HttpResponse.ok(workflowJobService.getJob(accountUid, id, JobType.MODEL_PREPARATION, bearerToken))
    }
}
