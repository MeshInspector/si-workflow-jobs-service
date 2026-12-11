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
import io.smileinspector.workflowjobs.dto.articulation.CreateArticulationRequestDto
import io.smileinspector.workflowjobs.dto.articulation.StartArticulationRequestDto
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.service.AccessControlService
import io.smileinspector.workflowjobs.service.ArticulationJobService
import io.smileinspector.workflowjobs.service.IDEMPOTENCY_KEY_HEADER
import io.smileinspector.workflowjobs.service.IdempotencyService
import io.smileinspector.workflowjobs.service.WorkflowJobService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid

@Controller("/v1/articulation")
@OpenAPIGroup("public", "private")
@PermissionsAllowed(Permission.ALLOW_AI_ARTICULATION, Permission.ROOT_ADMIN)
@Tag(name = "Articulation Jobs")
open class ArticulationJobsController(
    private val articulationJobService: ArticulationJobService,
    private val workflowJobService: WorkflowJobService,
    private val accessControlService: AccessControlService,
    private val idempotencyService: IdempotencyService,
    private val userSecurityContext: UserSecurityContext
) {

    @Post
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Create an articulation job",
        description = "Registers a job for the two jaw scans, already stored in a case, with their roles; " +
            "then the client calls start. 403 if the caller cannot both read and write cases, 400 if the " +
            "case or a scan cannot be read."
    )
    open suspend fun createJob(
        @Header(IDEMPOTENCY_KEY_HEADER) @Nullable idempotencyKey: String?,
        @Body @Valid request: CreateArticulationRequestDto,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<JobCreatedResponseDto> {
        val userUid = userSecurityContext.getCurrentUserUid().toString()
        accessControlService.requireCasePermissions()

        return idempotencyService.createJob(userUid, JobType.ARTICULATION, idempotencyKey, request) {
            val accountUid = accessControlService.accountForCase(request.caseCode, bearerToken)
            articulationJobService.create(accountUid, userUid, bearerToken, request)
        }
    }

    @Post("/{id}/start")
    @Operation(
        summary = "Start an articulation job",
        description = "Both model ids are optional; " +
            "omit the body to run the registry defaults. Answers 200 with no body - the job is queued, " +
            "and everything that follows comes from `GET /v1/articulation/{id}`. Send an " +
            "`Idempotency-Key`: a retried start is then replayed instead of refused."
    )
    open suspend fun startJob(
        @PathVariable id: String,
        @Header(IDEMPOTENCY_KEY_HEADER) @Nullable idempotencyKey: String?,
        @Body @Nullable request: StartArticulationRequestDto?
    ): HttpResponse<Unit> {
        val userUid = userSecurityContext.getCurrentUserUid().toString()
        val body = request ?: StartArticulationRequestDto()

        return idempotencyService.startJob(userUid, JobType.ARTICULATION, id, idempotencyKey, body) {
            val accountUid = accessControlService.accountForJob(id, JobType.ARTICULATION)
            articulationJobService.start(accountUid, id, body)
        }
    }

    @Get
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Find the jobs of a case",
        description = "Lists the case's jobs of this type, newest first, optionally only those in one `status`. " +
            "Entries carry no files: read a job with `GET /v1/articulation/{id}` for them."
    )
    open suspend fun findJobs(
        @QueryValue caseCode: String,
        @QueryValue @Nullable status: String?,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<List<JobResponseDto>> {
        val accountUid = accessControlService.accountForCase(caseCode, bearerToken)
        return HttpResponse.ok(workflowJobService.findJobs(accountUid, caseCode, JobType.ARTICULATION, status))
    }

    @Get("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Read an articulation job",
        description = "Returns the job: its status and, once it reaches Completed, one `output` entry per " +
            "result file in the case under `articulation/{id}/result/`, next to the `request.json` start wrote, with a download URL. `output.json` " +
            "carries the answer - the transform " +
            "that closes the bite, not a mesh; `pair.png` is the picture the network was shown, kept for " +
            "looking at afterwards. `upper.ply`, `upper.bin`, `lower.ply`, `lower.bin` are the segmentation " +
            "of each jaw, the same files a segmentation job answers with. This is the endpoint a client polls."
    )
    open suspend fun getJob(
        @PathVariable id: String,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<JobResponseDto> {
        val accountUid = accessControlService.accountForJob(id, JobType.ARTICULATION)
        return HttpResponse.ok(workflowJobService.getJob(accountUid, id, JobType.ARTICULATION, bearerToken))
    }
}
