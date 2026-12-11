package io.smileinspector.workflowjobs.controller.internal

import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.PathVariable
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.Status
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.micronaut.security.rules.SecurityRule
import io.smileinspector.workflowjobs.auth.annotation.PermissionsAllowed
import io.smileinspector.workflowjobs.auth.apikey.InternalApi
import io.smileinspector.workflowjobs.dto.JobCallbackDto
import io.smileinspector.workflowjobs.dto.OutputUrlsRequestDto
import io.smileinspector.workflowjobs.dto.OutputUrlsResponseDto
import io.smileinspector.workflowjobs.exception.JobNotFoundException
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.service.WorkflowJobService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid

@Controller("/v1/{type}")
@OpenAPIGroup("private")
@PermissionsAllowed(SecurityRule.IS_ANONYMOUS)
@SecurityRequirement(name = "InternalApiKey")
@InternalApi
@Tag(name = "Jobs Internal")
open class InternalJobsController(
    private val workflowJobService: WorkflowJobService
) {

    @Post("/{jobUid}/callback")
    @Status(HttpStatus.NO_CONTENT)
    @Operation(
        summary = "Report job completion",
        description = "Callback from the worker (geom, or the CBCT result copier). Authenticated with the shared " +
            "API key, not a user token. A callback for a job that is no longer Started is ignored, so a retry is " +
            "harmless."
    )
    open suspend fun handleCallback(
        @PathVariable type: String,
        @PathVariable jobUid: String,
        @Body @Valid callback: JobCallbackDto
    ) {
        workflowJobService.handleCallback(jobUid, jobType(type), callback)
    }

    @Post("/{jobUid}/output/presigned-urls")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Reserve upload slots for the job output",
        description = "Called by the worker with the exact paths it is about to write. Returns one upload URL per " +
            "path, into the job's result folder in its case. Asking twice for the same path returns the file " +
            "that already exists rather than registering it again."
    )
    open suspend fun reserveOutputUrls(
        @PathVariable type: String,
        @PathVariable jobUid: String,
        @Body @Valid request: OutputUrlsRequestDto
    ): HttpResponse<OutputUrlsResponseDto> = HttpResponse.status<OutputUrlsResponseDto>(HttpStatus.CREATED)
        .body(workflowJobService.reserveOutputUrls(jobUid, jobType(type), request))

    private fun jobType(route: String) =
        JobType.entries.find { it.route == route } ?: throw JobNotFoundException("Job type $route not found")
}
