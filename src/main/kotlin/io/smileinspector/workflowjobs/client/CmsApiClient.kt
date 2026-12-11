package io.smileinspector.workflowjobs.client

import io.micronaut.http.HttpHeaders
import io.micronaut.http.HttpResponse
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Header
import io.micronaut.http.annotation.PathVariable
import io.micronaut.http.annotation.Post
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.ResponseClosedException
import io.micronaut.retry.annotation.Retryable
import io.smileinspector.workflowjobs.client.dto.CaseDto
import io.smileinspector.workflowjobs.client.dto.CaseFilePathsDto
import io.smileinspector.workflowjobs.client.dto.CaseFileUrlDto
import io.smileinspector.workflowjobs.client.dto.CaseUploadsCompleteDto
import io.smileinspector.workflowjobs.client.dto.JobEventDto
import io.smileinspector.workflowjobs.client.dto.MeteredActionRequestDto

// ignoreLock: the user may have the case open in a desktop app while the job runs.
// A 404 comes back as null or as a response, never as an exception.
@Client(id = "cms-api")
interface CmsApiClient {

    @Get("/v1/cases/{caseCode}")
    @Retryable(attempts = "3", delay = "100ms", includes = [ResponseClosedException::class])
    suspend fun getCase(
        @Header(HttpHeaders.AUTHORIZATION) token: String,
        @PathVariable caseCode: String
    ): CaseDto?

    @Post("/v1/cases/{caseCode}/files/download-url?ignoreLock=true&skipMirror={skipMirror}")
    @Retryable(attempts = "3", delay = "100ms", includes = [ResponseClosedException::class])
    suspend fun downloadUrls(
        @Header(HttpHeaders.AUTHORIZATION) token: String,
        @PathVariable caseCode: String,
        @Body request: CaseFilePathsDto,
        skipMirror: Boolean
    ): List<CaseFileUrlDto>?

    @Post("/v1/cases/{caseCode}/uploads/presigned-urls?ignoreLock=true&skipMirror={skipMirror}")
    @Retryable(attempts = "3", delay = "100ms", includes = [ResponseClosedException::class])
    suspend fun uploadUrls(
        @Header(HttpHeaders.AUTHORIZATION) token: String,
        @PathVariable caseCode: String,
        @Body request: CaseFilePathsDto,
        skipMirror: Boolean
    ): List<CaseFileUrlDto>?

    @Post("/v1/cases/{caseCode}/uploads/complete?ignoreLock=true")
    @Retryable(attempts = "3", delay = "100ms", includes = [ResponseClosedException::class])
    suspend fun completeUploads(
        @Header(HttpHeaders.AUTHORIZATION) token: String,
        @PathVariable caseCode: String,
        @Body request: CaseUploadsCompleteDto
    ): HttpResponse<Any>

    @Post("/v1/cases/{caseCode}/metered-actions")
    @Retryable(attempts = "3", delay = "100ms", includes = [ResponseClosedException::class])
    suspend fun performMeteredAction(
        @Header(HttpHeaders.AUTHORIZATION) token: String,
        @PathVariable caseCode: String,
        @Body request: MeteredActionRequestDto
    ): HttpResponse<Any>

    @Post("/v1/cases/{caseCode}/workflow-job-events")
    @Retryable(attempts = "3", delay = "100ms", includes = [ResponseClosedException::class])
    suspend fun logJobEvent(
        @Header(HttpHeaders.AUTHORIZATION) token: String,
        @PathVariable caseCode: String,
        @Body request: JobEventDto
    ): HttpResponse<Any>
}
