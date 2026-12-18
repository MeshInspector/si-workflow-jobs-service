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
import io.smileinspector.workflowjobs.controller.startJob
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.JobResponseDto
import io.smileinspector.workflowjobs.dto.finalposition.CreateFinalPositionRequestDto
import io.smileinspector.workflowjobs.dto.finalposition.StartFinalPositionRequestDto
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.service.AccessControlService
import io.smileinspector.workflowjobs.service.FinalPositionJobService
import io.smileinspector.workflowjobs.service.IDEMPOTENCY_KEY_HEADER
import io.smileinspector.workflowjobs.service.IdempotencyService
import io.smileinspector.workflowjobs.service.WorkflowJobService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid

@Controller("/v1/final-position")
@OpenAPIGroup("public", "private")
@PermissionsAllowed(Permission.ALLOW_AI_FINAL_POSITION, Permission.ROOT_ADMIN)
@Tag(name = "Final Position Jobs")
open class FinalPositionJobsController(
    private val finalPositionJobService: FinalPositionJobService,
    private val workflowJobService: WorkflowJobService,
    private val accessControlService: AccessControlService,
    private val idempotencyService: IdempotencyService,
    private val userSecurityContext: UserSecurityContext
) {

    @Post
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Create a final position job",
        description = "Registers a job for one ZIP stored in a case or uploaded through the job, then the client " +
            "calls start. 403 if the caller cannot both read and write cases, 400 if the case or the ZIP cannot " +
            "be read."
    )
    open suspend fun createJob(
        @Header(IDEMPOTENCY_KEY_HEADER) @Nullable idempotencyKey: String?,
        @Body @Valid request: CreateFinalPositionRequestDto,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<JobCreatedResponseDto> {
        val userUid = userSecurityContext.getCurrentUserUid().toString()
        accessControlService.requireCasePermissions()

        return idempotencyService.createJob(userUid, JobType.FINAL_POSITION, idempotencyKey, request) {
            val accountUid = accessControlService.accountForCase(request.caseCode, bearerToken)
            finalPositionJobService.create(accountUid, userUid, bearerToken, request)
        }
    }

    @Post("/{id}/start")
    @Operation(
        summary = "Start a final position job",
        description = "The model id, the locked teeth and `metadata` are optional; omit the body to run the " +
            "registry default. Answers 200 with no body — the job is queued, and everything that follows comes " +
            "from `GET /v1/final-position/{id}`. Send an `Idempotency-Key`: a retried start is then replayed " +
            "instead of refused."
    )
    open suspend fun startJob(
        @PathVariable id: String,
        @Header(IDEMPOTENCY_KEY_HEADER) @Nullable idempotencyKey: String?,
        @Body @Nullable request: StartFinalPositionRequestDto?
    ): HttpResponse<Unit> {
        val userUid = userSecurityContext.getCurrentUserUid().toString()
        val body = request ?: StartFinalPositionRequestDto()

        return idempotencyService.startJob(userUid, JobType.FINAL_POSITION, id, idempotencyKey, body) {
            val accountUid = accessControlService.accountForJob(id, JobType.FINAL_POSITION)
            finalPositionJobService.start(accountUid, id, body)
        }
    }

    @Get
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Find the jobs of a case",
        description = "Lists the case's jobs of this type, newest first, optionally only those in one `status`. " +
            "Entries carry no files: read a job with `GET /v1/final-position/{id}` for them."
    )
    open suspend fun findJobs(
        @QueryValue caseCode: String,
        @QueryValue @Nullable status: String?,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<List<JobResponseDto>> {
        val accountUid = accessControlService.accountForCase(caseCode, bearerToken)
        return HttpResponse.ok(workflowJobService.findJobs(accountUid, caseCode, JobType.FINAL_POSITION, status))
    }

    @Get("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Read a final position job",
        description = "Returns the job: its status and, once it reaches Completed, `output.json` under " +
            "`final-position/{id}/result/` with a download URL — the model's answer, a transform per tooth. " +
            "This is the endpoint a client polls."
    )
    open suspend fun getJob(
        @PathVariable id: String,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<JobResponseDto> {
        val accountUid = accessControlService.accountForJob(id, JobType.FINAL_POSITION)
        return HttpResponse.ok(workflowJobService.getJob(accountUid, id, JobType.FINAL_POSITION, bearerToken))
    }
}
