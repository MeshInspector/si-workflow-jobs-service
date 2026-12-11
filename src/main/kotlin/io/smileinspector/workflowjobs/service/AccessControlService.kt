package io.smileinspector.workflowjobs.service

import io.smileinspector.workflowjobs.auth.context.UserSecurityContext
import io.smileinspector.workflowjobs.auth.permission.Permission
import io.smileinspector.workflowjobs.exception.AccessDeniedException
import io.smileinspector.workflowjobs.model.JobType
import jakarta.inject.Singleton

@Singleton
open class AccessControlService(
    private val workflowJobService: WorkflowJobService,
    private val cmsCaseService: CmsCaseService,
    private val userSecurityContext: UserSecurityContext
) {

    open fun requireCasePermissions() {
        if (userSecurityContext.hasRootPermission()) return
        if (!userSecurityContext.hasPermission(Permission.CMS_CASES_READ) ||
            !userSecurityContext.hasPermission(Permission.CMS_CASES_WRITE)
        ) {
            throw AccessDeniedException("Reading and writing cases is required to run a job on a case")
        }
    }

    open suspend fun accountForCase(caseCode: String, bearerToken: String): String {
        if (!userSecurityContext.hasRootPermission()) return ownAccountUid()
        return cmsCaseService.caseOf(caseCode, bearerToken).accountUid
    }

    open suspend fun accountForJob(jobUid: String, jobType: JobType): String {
        if (!userSecurityContext.hasRootPermission()) return ownAccountUid()
        return workflowJobService.requireJob(jobUid, jobType).accountUid
    }

    open suspend fun accountForList(accountId: String?, caseCode: String?, bearerToken: String): String {
        if (accountId == null) return caseCode?.let { accountForCase(it, bearerToken) } ?: ownAccountUid()
        if (accountId != ownAccountUid() && !userSecurityContext.hasRootPermission()) {
            throw AccessDeniedException("Only a root admin may read the jobs of another account")
        }
        return accountId
    }

    open fun userForList(userId: String?): String? {
        if (seesWholeAccount()) return userId
        val own = currentUserUid()
        if (userId != null && userId != own) {
            throw AccessDeniedException("Only an account admin may read the jobs of another user")
        }
        return own
    }

    private fun seesWholeAccount() = userSecurityContext.hasRootPermission() ||
        userSecurityContext.hasPermission(Permission.ACCOUNT_ADMIN) ||
        userSecurityContext.hasPermission(Permission.VIEW_ALL_ACCOUNT_CASES)

    private fun ownAccountUid() = userSecurityContext.getAccountUid().toString()

    private fun currentUserUid() = userSecurityContext.getCurrentUserUid().toString()
}
