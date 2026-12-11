package io.smileinspector.workflowjobs.service

import io.smileinspector.workflowjobs.dto.JobPageDto
import io.smileinspector.workflowjobs.mapper.toResponse
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import java.util.UUID

const val MAX_PAGE_SIZE = 200

@Singleton
open class JobMonitoringService(
    private val workflowJobRepository: WorkflowJobRepository,
    private val accessControlService: AccessControlService
) {

    open suspend fun findJobs(
        accountId: String?,
        userId: String?,
        caseCode: String?,
        limit: Int,
        cursor: String?,
        bearerToken: String
    ): JobPageDto {
        require(limit in 1..MAX_PAGE_SIZE) { "limit must be between 1 and $MAX_PAGE_SIZE" }
        require(cursor == null || runCatching { UUID.fromString(cursor) }.isSuccess) {
            "cursor is not one this service returned"
        }

        val account = accessControlService.accountForList(accountId, caseCode, bearerToken)
        val user = accessControlService.userForList(userId)
        val found = workflowJobRepository.findByAccount(account, user, caseCode, cursor)
            .take(limit + 1)
            .toList()
        val page = found.take(limit)

        val nextCursor = if (found.size > limit) page.last().uid else null
        return JobPageDto(page.map { it.toResponse() }, nextCursor)
    }
}
