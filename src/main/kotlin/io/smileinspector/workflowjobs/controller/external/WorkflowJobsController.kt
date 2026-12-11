package io.smileinspector.workflowjobs.controller.external

import io.micronaut.core.annotation.Nullable
import io.micronaut.http.HttpHeaders
import io.micronaut.http.HttpResponse
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Header
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.QueryValue
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.micronaut.security.rules.SecurityRule
import io.smileinspector.workflowjobs.auth.annotation.PermissionsAllowed
import io.smileinspector.workflowjobs.dto.JobPageDto
import io.smileinspector.workflowjobs.service.JobMonitoringService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag

@Controller("/v1/workflow-jobs")
@OpenAPIGroup("public", "private")
@PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
@Tag(name = "Workflow Jobs")
open class WorkflowJobsController(
    private val jobMonitoringService: JobMonitoringService
) {

    @Get
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Find jobs of every type",
        description = "Newest first, optionally only one `caseCode`. A user sees their own jobs. An account " +
            "admin, or a user who sees all the account's cases, sees the whole account and may narrow it to one " +
            "`userId`. A root admin may name another `accountId`; without it, the case's own account, or their " +
            "own. Pass `nextCursor` back as `cursor` for the next page."
    )
    open suspend fun findJobs(
        @QueryValue @Nullable accountId: String?,
        @QueryValue @Nullable userId: String?,
        @QueryValue @Nullable caseCode: String?,
        @QueryValue(defaultValue = "50") limit: Int,
        @QueryValue @Nullable cursor: String?,
        @Header(HttpHeaders.AUTHORIZATION) bearerToken: String
    ): HttpResponse<JobPageDto> = HttpResponse.ok(
        jobMonitoringService.findJobs(accountId, userId, caseCode, limit, cursor, bearerToken)
    )
}
