package io.smileinspector.workflowjobs.service

import io.micronaut.http.HttpStatus
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.smileinspector.workflowjobs.client.CmsApiClient
import io.smileinspector.workflowjobs.client.dto.CaseDto
import io.smileinspector.workflowjobs.client.dto.CaseFilePathsDto
import io.smileinspector.workflowjobs.client.dto.CaseFileUrlDto
import io.smileinspector.workflowjobs.client.dto.CaseUploadsCompleteDto
import jakarta.inject.Singleton

@Singleton
open class CmsCaseService(private val cmsApiClient: CmsApiClient) {

    open suspend fun caseOf(caseCode: String, token: String): CaseDto =
        withCaseAccess(caseCode) { cmsApiClient.getCase(token, caseCode) } ?: throw caseNotAvailable(caseCode)

    open suspend fun downloadUrls(caseCode: String, paths: List<String>, token: String, skipMirror: Boolean): Map<String, String> {
        val urls = withCaseAccess(caseCode) { cmsApiClient.downloadUrls(token, caseCode, CaseFilePathsDto(paths), skipMirror) }
            ?.associate { it.filePath to it.url }
            ?: throw caseNotAvailable(caseCode)

        val missing = paths.filterNot { it in urls }
        require(missing.isEmpty()) {
            if (missing.size == 1) {
                "File on path ${missing.single()} not found for case $caseCode"
            } else {
                "Files on paths ${missing.joinToString()} not found for case $caseCode"
            }
        }
        return urls
    }

    open suspend fun uploadUrls(caseCode: String, paths: List<String>, token: String, skipMirror: Boolean): List<CaseFileUrlDto> =
        withCaseAccess(caseCode) { cmsApiClient.uploadUrls(token, caseCode, CaseFilePathsDto(paths), skipMirror) }
            ?: throw caseNotAvailable(caseCode)

    open suspend fun completeUploads(caseCode: String, uids: List<String>, token: String) {
        val response = withCaseAccess(caseCode) {
            cmsApiClient.completeUploads(token, caseCode, CaseUploadsCompleteDto(uids))
        }
        if (response.status == HttpStatus.NOT_FOUND) throw caseNotAvailable(caseCode)
    }

    private suspend fun <T> withCaseAccess(caseCode: String, call: suspend () -> T): T = try {
        call()
    } catch (exception: HttpClientResponseException) {
        if (exception.status != HttpStatus.FORBIDDEN && exception.status != HttpStatus.NOT_FOUND) throw exception
        throw caseNotAvailable(caseCode, exception)
    }

    private fun caseNotAvailable(caseCode: String, cause: Exception? = null) =
        IllegalArgumentException("Case $caseCode is not found or not available to the user", cause)
}
