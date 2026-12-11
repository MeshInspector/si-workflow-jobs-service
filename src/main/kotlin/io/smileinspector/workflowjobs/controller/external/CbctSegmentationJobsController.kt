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
import io.smileinspector.workflowjobs.dto.cbct.CreateCbctSegmentationRequestDto
import io.smileinspector.workflowjobs.dto.cbct.StartCbctSegmentationRequestDto
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.service.AccessControlService
import io.smileinspector.workflowjobs.service.CbctSegmentationJobService
import io.smileinspector.workflowjobs.service.IDEMPOTENCY_KEY_HEADER
import io.smileinspector.workflowjobs.service.IdempotencyService
import io.smileinspector.workflowjobs.service.WorkflowJobService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid

@Controller("/v1/cbct-segmentation")
@OpenAPIGroup("public", "private")
@PermissionsAllowed(Permission.ALLOW_AI_CBCT_SEGMENTATION, Permission.ROOT_ADMIN)
@Tag(name = "CBCT Segmentation Jobs")
open class CbctSegmentationJobsController(
    private val cbctSegmentationJobService: CbctSegmentationJobService,
    private val workflowJobService: WorkflowJobService,
    private val accessControlService: AccessControlService,
    private val idempotencyService: IdempotencyService,
    private val userSecurityContext: UserSecurityContext
) {

    @Post
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Create a CBCT segmentation job",
        description = "Registers a job for an archive already stored in a case, then the client calls start. " +
            "403 if the caller cannot both read and write cases, 400 if the case or the archive cannot be read."
    )
    open suspend fun createJob(
        @Header(IDEMPOTENCY_KEY_HEADER) @Nullable idempotencyKey: String?,
        @Body @Valid request: CreateCbctSegmentationRequestDto,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<JobCreatedResponseDto> {
        val userUid = userSecurityContext.getCurrentUserUid().toString()
        accessControlService.requireCasePermissions()

        return idempotencyService.createJob(userUid, JobType.CBCT_SEGMENTATION, idempotencyKey, request) {
            val accountUid = accessControlService.accountForCase(request.caseCode, bearerToken)
            cbctSegmentationJobService.create(accountUid, userUid, bearerToken, request)
        }
    }

    @Post("/{id}/start")
    @Operation(
        summary = "Start a CBCT segmentation job",
        description = "Checks the archive is in the case and answers 200 with no body; the archive is sent for " +
            "segmentation in the background, and everything that follows comes from " +
            "`GET /v1/cbct-segmentation/{id}`. 400 if the case or the archive cannot be read."
    )
    open suspend fun startJob(
        @PathVariable id: String,
        @Header(IDEMPOTENCY_KEY_HEADER) @Nullable idempotencyKey: String?,
        @Body @Nullable request: StartCbctSegmentationRequestDto?
    ): HttpResponse<Unit> {
        val userUid = userSecurityContext.getCurrentUserUid().toString()
        val body = request ?: StartCbctSegmentationRequestDto()

        return idempotencyService.startJob(userUid, JobType.CBCT_SEGMENTATION, id, idempotencyKey, body) {
            val accountUid = accessControlService.accountForJob(id, JobType.CBCT_SEGMENTATION)
            cbctSegmentationJobService.start(accountUid, id, body)
        }
    }

    @Get
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Find the jobs of a case",
        description = "Lists the case's jobs of this type, newest first, optionally only those in one `status`. " +
            "Entries carry no files: read a job with `GET /v1/cbct-segmentation/{id}` for them."
    )
    open suspend fun findJobs(
        @QueryValue caseCode: String,
        @QueryValue @Nullable status: String?,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<List<JobResponseDto>> {
        val accountUid = accessControlService.accountForCase(caseCode, bearerToken)
        return HttpResponse.ok(workflowJobService.findJobs(accountUid, caseCode, JobType.CBCT_SEGMENTATION, status))
    }

    @Get("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Read a CBCT segmentation job",
        description = "Returns the job as stored: this service follows the segmentation on its own, so a read " +
            "never waits on it. Every file is named by its path in the case. `output` lists the results once the " +
            "job reaches Completed, under `cbct-segmentation/{id}/result/`, and only then do the files carry a " +
            "`downloadUrl`, valid 15 minutes and null for a file the caller can no longer read in the case."
    )
    open suspend fun getJob(
        @PathVariable id: String,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<JobResponseDto> {
        val accountUid = accessControlService.accountForJob(id, JobType.CBCT_SEGMENTATION)
        return HttpResponse.ok(workflowJobService.getJob(accountUid, id, JobType.CBCT_SEGMENTATION, bearerToken))
    }
}
