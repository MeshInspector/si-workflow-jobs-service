package io.smileinspector.workflowjobs.controller

import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.service.IdempotencyService

const val IDEMPOTENT_REPLAYED_HEADER = "Idempotent-Replayed"

suspend fun <T : Any> IdempotencyService.withIdempotency(
    scope: String,
    idempotencyKey: String?,
    route: String,
    body: Any?,
    responseType: Class<T>,
    successStatus: Int,
    block: suspend () -> T
): HttpResponse<T> {
    if (idempotencyKey.isNullOrBlank()) {
        return HttpResponse.status<T>(HttpStatus.valueOf(successStatus)).body(block())
    }

    val outcome = runOnce(
        scope = scope,
        idempotencyKey = idempotencyKey,
        requestFingerprint = fingerprintOf(route, body),
        responseType = responseType,
        successStatus = successStatus,
        block = block
    )

    return HttpResponse.status<T>(HttpStatus.valueOf(outcome.statusCode))
        .header(IDEMPOTENT_REPLAYED_HEADER, outcome.replayed.toString())
        .body(outcome.value)
}

suspend fun IdempotencyService.withIdempotencyNoBody(
    scope: String,
    idempotencyKey: String?,
    route: String,
    body: Any?,
    successStatus: Int,
    block: suspend () -> Unit
): HttpResponse<Unit> {
    if (idempotencyKey.isNullOrBlank()) {
        block()
        return HttpResponse.status(HttpStatus.valueOf(successStatus))
    }

    val outcome = runOnceWithoutBody(
        scope = scope,
        idempotencyKey = idempotencyKey,
        requestFingerprint = fingerprintOf(route, body),
        successStatus = successStatus,
        block = block
    )

    return HttpResponse.status<Unit>(HttpStatus.valueOf(outcome.statusCode))
        .header(IDEMPOTENT_REPLAYED_HEADER, outcome.replayed.toString())
}

// The route comes from the job type, so every controller builds the same fingerprint.
suspend fun IdempotencyService.createJob(
    userUid: String,
    jobType: JobType,
    idempotencyKey: String?,
    request: Any,
    block: suspend () -> JobCreatedResponseDto
): HttpResponse<JobCreatedResponseDto> = withIdempotency(
    userUid, idempotencyKey, "POST /v1/${jobType.route}", request, JobCreatedResponseDto::class.java,
    HttpStatus.CREATED.code, block
)

suspend fun IdempotencyService.startJob(
    userUid: String,
    jobType: JobType,
    jobUid: String,
    idempotencyKey: String?,
    request: Any,
    block: suspend () -> Unit
): HttpResponse<Unit> = withIdempotencyNoBody(
    userUid, idempotencyKey, "POST /v1/${jobType.route}/$jobUid/start", request, HttpStatus.OK.code, block
)
