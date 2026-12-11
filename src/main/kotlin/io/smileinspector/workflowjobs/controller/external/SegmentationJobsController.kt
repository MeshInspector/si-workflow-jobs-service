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
import io.smileinspector.workflowjobs.dto.segmentation.CreateSegmentationRequestDto
import io.smileinspector.workflowjobs.dto.segmentation.StartSegmentationRequestDto
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.service.AccessControlService
import io.smileinspector.workflowjobs.service.IDEMPOTENCY_KEY_HEADER
import io.smileinspector.workflowjobs.service.IdempotencyService
import io.smileinspector.workflowjobs.service.SegmentationJobService
import io.smileinspector.workflowjobs.service.WorkflowJobService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid

@Controller("/v1/segmentation")
@OpenAPIGroup("public", "private")
@PermissionsAllowed(Permission.ALLOW_AI_SEGMENTATION, Permission.ROOT_ADMIN)
@Tag(name = "Segmentation Jobs")
open class SegmentationJobsController(
    private val segmentationJobService: SegmentationJobService,
    private val workflowJobService: WorkflowJobService,
    private val accessControlService: AccessControlService,
    private val idempotencyService: IdempotencyService,
    private val userSecurityContext: UserSecurityContext
) {

    @Post
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Create a segmentation job",
        description = "Registers a job for scans already stored in a case, then the client calls start. " +
            "403 if the caller cannot both read and write cases, 400 if the case or a file cannot be read."
    )
    open suspend fun createJob(
        @Header(IDEMPOTENCY_KEY_HEADER) @Nullable idempotencyKey: String?,
        @Body @Valid request: CreateSegmentationRequestDto,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<JobCreatedResponseDto> {
        val userUid = userSecurityContext.getCurrentUserUid().toString()
        accessControlService.requireCasePermissions()

        return idempotencyService.createJob(userUid, JobType.SEGMENTATION, idempotencyKey, request) {
            val accountUid = accessControlService.accountForCase(request.caseCode, bearerToken)
            segmentationJobService.create(accountUid, userUid, bearerToken, request)
        }
    }

    @Post("/{id}/start")
    @Operation(
        summary = "Start a segmentation job",
        description = "Both model ids are optional; " +
            "omit the body to run the registry defaults. Answers 200 with no body — the job is queued, " +
            "and everything that follows comes from `GET /v1/segmentation/{id}`. Send an " +
            "`Idempotency-Key`: a retried start is then replayed instead of refused."
    )
    open suspend fun startJob(
        @PathVariable id: String,
        @Header(IDEMPOTENCY_KEY_HEADER) @Nullable idempotencyKey: String?,
        @Body @Nullable request: StartSegmentationRequestDto?
    ): HttpResponse<Unit> {
        val userUid = userSecurityContext.getCurrentUserUid().toString()
        val body = request ?: StartSegmentationRequestDto()

        return idempotencyService.startJob(userUid, JobType.SEGMENTATION, id, idempotencyKey, body) {
            val accountUid = accessControlService.accountForJob(id, JobType.SEGMENTATION)
            segmentationJobService.start(accountUid, id, body)
        }
    }

    @Get
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Find the jobs of a case",
        description = "Lists the case's jobs of this type, newest first, optionally only those in one `status`. " +
            "Entries carry no files: read a job with `GET /v1/segmentation/{id}` for them."
    )
    open suspend fun findJobs(
        @QueryValue caseCode: String,
        @QueryValue @Nullable status: String?,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<List<JobResponseDto>> {
        val accountUid = accessControlService.accountForCase(caseCode, bearerToken)
        return HttpResponse.ok(workflowJobService.findJobs(accountUid, caseCode, JobType.SEGMENTATION, status))
    }

    @Get("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Read a segmentation job",
        description = "Returns the job: its status and, once it reaches Completed, one `output` entry per " +
            "result file in the case under `segmentation/{id}/result/`, next to the `request.json` start wrote, with a download URL: `output.ply`, `output.bin`, `output.json` " +
            "for a job without roles, `<role>.ply`, `<role>.bin`, `<role>.json` per jaw for one with roles. " +
            "This is the endpoint a client polls."
    )
    open suspend fun getJob(
        @PathVariable id: String,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<JobResponseDto> {
        val accountUid = accessControlService.accountForJob(id, JobType.SEGMENTATION)
        return HttpResponse.ok(workflowJobService.getJob(accountUid, id, JobType.SEGMENTATION, bearerToken))
    }
}
