package io.smileinspector.workflowjobs.controller

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.core.convert.exceptions.ConversionErrorException
import io.micronaut.http.HttpHeaders
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.MutableHttpResponse
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Error
import io.micronaut.http.server.exceptions.NotFoundException
import io.micronaut.security.authentication.AuthorizationException
import io.smileinspector.workflowjobs.dto.ErrorResponseDto
import io.smileinspector.workflowjobs.exception.DomainException
import io.smileinspector.workflowjobs.exception.IdempotencyConflictException
import jakarta.validation.ConstraintViolationException

private val logger = KotlinLogging.logger {}

private const val IDEMPOTENCY_RETRY_AFTER_SECONDS = "1"

// For an enum field serde names the values it takes; the rest of its message is internal
private val ENUM_VALUE_ERROR = Regex("""Expected one of \[[^\]]*] but was '[^']*'""")

@Controller
open class GlobalExceptionHandler {

    @Error(exception = DomainException::class, global = true)
    fun handleDomain(
        request: HttpRequest<*>,
        exception: DomainException
    ): HttpResponse<ErrorResponseDto> {
        if (exception.status.code >= HttpStatus.INTERNAL_SERVER_ERROR.code) {
            logger.error(exception) { "${exception.status.code} on ${request.path}" }
        }

        return error(request, exception.status, exception.clientMessage ?: exception.message)
    }

    @Error(exception = IdempotencyConflictException::class, global = true)
    fun handleIdempotencyConflict(
        request: HttpRequest<*>,
        exception: IdempotencyConflictException
    ): HttpResponse<ErrorResponseDto> = error(request, exception.status, exception.message)
        .header(HttpHeaders.RETRY_AFTER, IDEMPOTENCY_RETRY_AFTER_SECONDS)

    @Error(exception = AuthorizationException::class, global = true)
    fun handleAuthorization(
        request: HttpRequest<*>,
        exception: AuthorizationException
    ): HttpResponse<ErrorResponseDto> = if (exception.isForbidden) {
        error(request, HttpStatus.FORBIDDEN, "You do not have permission to perform this action")
    } else {
        error(request, HttpStatus.UNAUTHORIZED, "Invalid or missing credentials")
    }

    @Error(exception = ConstraintViolationException::class, global = true)
    fun handleConstraintViolation(
        request: HttpRequest<*>,
        exception: ConstraintViolationException
    ): HttpResponse<ErrorResponseDto> = error(
        request,
        HttpStatus.BAD_REQUEST,
        exception.constraintViolations
            .mapNotNull { it.message }
            .sorted()
            .joinToString("; ")
            .ifBlank { "Invalid request parameters" }
    )

    @Error(exception = IllegalArgumentException::class, global = true)
    fun handleIllegalArgument(
        request: HttpRequest<*>,
        exception: IllegalArgumentException
    ): HttpResponse<ErrorResponseDto> =
        error(request, HttpStatus.BAD_REQUEST, exception.message ?: "Invalid request parameters")

    @Error(exception = ConversionErrorException::class, global = true)
    fun handleConversionError(
        request: HttpRequest<*>,
        exception: ConversionErrorException
    ): HttpResponse<ErrorResponseDto> = error(
        request,
        HttpStatus.BAD_REQUEST,
        ENUM_VALUE_ERROR.find(exception.message.orEmpty())?.let { "Error parsing the request: ${it.value}" }
            ?: "Error parsing the request"
    )

    @Error(exception = NotFoundException::class, global = true)
    fun handleNotFound(
        request: HttpRequest<*>,
        exception: NotFoundException
    ): HttpResponse<ErrorResponseDto> =
        error(request, HttpStatus.NOT_FOUND, "Page not found: ${request.path}")

    @Error(exception = RuntimeException::class, global = true)
    fun handleUnexpected(
        request: HttpRequest<*>,
        exception: RuntimeException
    ): HttpResponse<ErrorResponseDto> {
        logger.error(exception) { "Unexpected error while handling request ${request.path}" }
        return error(request, HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred")
    }

    private fun error(
        request: HttpRequest<*>,
        status: HttpStatus,
        message: String?
    ): MutableHttpResponse<ErrorResponseDto> {
        logger.warn { "${status.code} on ${request.path}: $message" }
        return HttpResponse.status<ErrorResponseDto>(status).body(
            ErrorResponseDto(
                status = status.code,
                error = status.reason,
                message = message ?: status.reason,
                path = request.path
            )
        )
    }
}
