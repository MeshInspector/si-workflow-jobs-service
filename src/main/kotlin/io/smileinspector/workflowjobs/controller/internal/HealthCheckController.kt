package io.smileinspector.workflowjobs.controller.internal

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Produces
import io.micronaut.security.rules.SecurityRule
import io.smileinspector.workflowjobs.auth.annotation.PermissionsAllowed
import io.smileinspector.workflowjobs.dto.HealthCheckResponseDto
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import io.swagger.v3.oas.annotations.Hidden
import kotlinx.coroutines.CancellationException

const val HEALTH_CHECK_PATH = "/v1/workflow-jobs/health"

private val logger = KotlinLogging.logger {}

@Controller
@PermissionsAllowed(SecurityRule.IS_ANONYMOUS)
@Hidden
open class HealthCheckController(private val workflowJobRepository: WorkflowJobRepository) {

    @Get("/status")
    @Produces(MediaType.APPLICATION_JSON)
    open suspend fun status(): HttpResponse<HealthCheckResponseDto> = HttpResponse.ok(HealthCheckResponseDto())

    @Get(HEALTH_CHECK_PATH)
    @Produces(MediaType.APPLICATION_JSON)
    open suspend fun health(): HttpResponse<HealthCheckResponseDto> =
        try {
            workflowJobRepository.ping()
            HttpResponse.ok(HealthCheckResponseDto())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e) { "Database health check failed" }
            HttpResponse.status<HealthCheckResponseDto>(HttpStatus.SERVICE_UNAVAILABLE)
                .body(HealthCheckResponseDto(status = "DOWN", message = "Database is unavailable"))
        }
}
