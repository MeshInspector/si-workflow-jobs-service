package io.smileinspector.workflowjobs.mock

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Replaces
import io.micronaut.context.annotation.Requires
import io.micronaut.http.HttpResponse
import io.mockk.coEvery
import io.mockk.mockk
import io.smileinspector.workflowjobs.client.CmsApiClient
import io.smileinspector.workflowjobs.client.dto.CaseDto
import io.smileinspector.workflowjobs.client.dto.CaseFilePathsDto
import io.smileinspector.workflowjobs.client.dto.CaseFileUrlDto
import io.smileinspector.workflowjobs.service.PresignedUploader
import io.smileinspector.workflowjobs.service.ServiceTokenIssuer
import jakarta.inject.Singleton

const val TEST_SERVICE_BEARER = "Bearer pt-test"
const val TEST_WORKER_TOKEN = "pt-worker"

const val REAL_CMS_CLIENT_ENV = "real-cms-client"

@Factory
class MockCmsApiClientFactory {

    @Singleton
    @Replaces(CmsApiClient::class)
    @Requires(notEnv = [REAL_CMS_CLIENT_ENV])
    fun cmsApiClient(): CmsApiClient = mockk<CmsApiClient> { resetToDefaults() }

    @Singleton
    @Replaces(PresignedUploader::class)
    fun presignedUploader(): PresignedUploader = mockk<PresignedUploader>(relaxed = true)

    @Singleton
    @Replaces(ServiceTokenIssuer::class)
    fun serviceTokenIssuer(): ServiceTokenIssuer = mockk<ServiceTokenIssuer> {
        coEvery { bearerFor(any(), any()) } returns TEST_SERVICE_BEARER
        coEvery { tokenFor(any(), any(), any()) } returns TEST_WORKER_TOKEN
    }
}

fun caseFileUrl(path: String) = "https://cases.test/$path?signed"

fun CmsApiClient.resetToDefaults() {
    val client = this
    coEvery { client.getCase(any(), any()) } returns CaseDto(TEST_ACCOUNT_UID.toString())
    coEvery { client.downloadUrls(any(), any(), any(), any()) } answers { urlsFor(thirdArg()) }
    coEvery { client.uploadUrls(any(), any(), any(), any()) } answers { urlsFor(thirdArg()) }
    coEvery { client.completeUploads(any(), any(), any()) } returns HttpResponse.noContent()
    coEvery { client.performMeteredAction(any(), any(), any()) } returns HttpResponse.ok()
    coEvery { client.logJobEvent(any(), any(), any()) } returns HttpResponse.noContent()
}

private fun urlsFor(request: CaseFilePathsDto) =
    request.filePaths.map { CaseFileUrlDto("uid-${it.substringAfterLast('/')}", it, caseFileUrl(it)) }
