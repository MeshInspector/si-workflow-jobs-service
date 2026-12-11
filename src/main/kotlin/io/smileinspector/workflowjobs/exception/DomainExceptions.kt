package io.smileinspector.workflowjobs.exception

import io.micronaut.http.HttpStatus

/**
 * Each exception has its own status, so a new one never becomes a 500 by mistake.
 * `clientMessage` is sent to the client; if it is null, `message` is sent.
 */
sealed class DomainException(
    message: String,
    val status: HttpStatus,
    val clientMessage: String? = null,
    cause: Throwable? = null
) : RuntimeException(message, cause)

class InvalidApiKeyException(message: String) :
    DomainException(message, HttpStatus.UNAUTHORIZED, clientMessage = "Invalid or missing credentials")

class InternalApiKeyUnavailableException(message: String, cause: Throwable? = null) :
    DomainException(message, HttpStatus.SERVICE_UNAVAILABLE, "Service temporarily unavailable", cause)

class AccessDeniedException(message: String) : DomainException(message, HttpStatus.FORBIDDEN)

class ModelNotFoundException(message: String) : DomainException(message, HttpStatus.NOT_FOUND)

class UnknownModelException(message: String, cause: Throwable) : DomainException(message, HttpStatus.BAD_REQUEST, cause = cause)

class JobNotFoundException(message: String) : DomainException(message, HttpStatus.NOT_FOUND)

class InvalidJobStateException(message: String) : DomainException(message, HttpStatus.CONFLICT)

class JobConcurrentlyModifiedException(message: String, cause: Throwable? = null) :
    DomainException(message, HttpStatus.CONFLICT, cause = cause)

class IdempotencyConflictException(message: String) : DomainException(message, HttpStatus.CONFLICT)

class IdempotencyKeyReusedException(message: String) :
    DomainException(message, HttpStatus.UNPROCESSABLE_ENTITY)

class RegistryUnavailableException(message: String, cause: Throwable? = null) :
    DomainException(message, HttpStatus.SERVICE_UNAVAILABLE, "Model registry is unavailable", cause)

class InferenceFailedException(message: String, cause: Throwable? = null) :
    DomainException(message, HttpStatus.BAD_GATEWAY, "Inference failed", cause)

class DentalMeshUnavailableException(message: String, cause: Throwable? = null) :
    DomainException(message, HttpStatus.BAD_GATEWAY, "Segmentation service is unavailable", cause)

class DentalMeshRateLimitedException(message: String) :
    DomainException(message, HttpStatus.SERVICE_UNAVAILABLE, "Segmentation service is busy, retry later")
