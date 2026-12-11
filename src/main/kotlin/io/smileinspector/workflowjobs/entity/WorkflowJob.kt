package io.smileinspector.workflowjobs.entity

import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.util.newUid
import software.amazon.awssdk.enhanced.dynamodb.extensions.annotations.DynamoDbVersionAttribute
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbAttribute
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSecondaryPartitionKey
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSecondarySortKey
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSortKey
import java.time.Instant

const val UID_IDX = "uid-index"
const val ACCOUNT_USER_IDX = "account-user-index"
const val POLLER_IDX = "poller-index"
const val ACCOUNT_CASE_IDX = "account-case-index"

fun accountUserKey(accountUid: String, userUid: String) = "$accountUid#$userUid"

fun accountCaseKey(accountUid: String, caseCode: String) = "$accountUid#$caseCode"

@DynamoDbBean
data class WorkflowJob(
    @get:DynamoDbPartitionKey
    @get:DynamoDbAttribute("accountUid")
    var accountUid: String = "",

    @get:DynamoDbSortKey
    @get:DynamoDbAttribute("uid")
    @get:DynamoDbSecondaryPartitionKey(indexNames = [UID_IDX])
    @get:DynamoDbSecondarySortKey(indexNames = [ACCOUNT_USER_IDX, POLLER_IDX, ACCOUNT_CASE_IDX])
    var uid: String = "",

    @get:DynamoDbAttribute("userUid")
    var userUid: String = "",

    @get:DynamoDbAttribute("jobType")
    var jobType: JobType = JobType.SEGMENTATION,

    @get:DynamoDbAttribute("status")
    var status: JobStatus = JobStatus.CREATED,

    @get:DynamoDbAttribute("referenceId")
    var referenceId: String? = null,

    @get:DynamoDbAttribute("caseCode")
    var caseCode: String? = null,

    @get:DynamoDbAttribute("meta")
    var meta: MutableMap<String, String> = mutableMapOf(),

    @get:DynamoDbAttribute("createdAt")
    var createdAt: String = "",

    @get:DynamoDbAttribute("updatedAt")
    var updatedAt: String = "",

    @get:DynamoDbAttribute("startedAt")
    var startedAt: String? = null,

    @get:DynamoDbAttribute("finishedAt")
    var finishedAt: String? = null,

    @get:DynamoDbAttribute("errorMessage")
    var errorMessage: String? = null,

    @get:DynamoDbAttribute("pollerName")
    @get:DynamoDbSecondaryPartitionKey(indexNames = [POLLER_IDX])
    var pollerName: String? = null,

    @get:DynamoDbVersionAttribute
    @get:DynamoDbAttribute("version")
    var version: Long? = null
) {

    /** Computed from other fields: the setter ignores the stored value, so it is always up to date. */
    @get:DynamoDbAttribute("accountUserUid")
    @get:DynamoDbSecondaryPartitionKey(indexNames = [ACCOUNT_USER_IDX])
    var accountUserUid: String
        get() = accountUserKey(accountUid, userUid)
        set(_) = Unit

    @get:DynamoDbAttribute("accountCaseCode")
    @get:DynamoDbSecondaryPartitionKey(indexNames = [ACCOUNT_CASE_IDX])
    var accountCaseCode: String?
        get() = caseCode?.let { accountCaseKey(accountUid, it) }
        set(_) = Unit

    companion object {
        fun create(
            accountUid: String,
            userUid: String,
            jobType: JobType,
            referenceId: String? = null
        ): WorkflowJob {
            val now = Instant.now().toString()

            return WorkflowJob(
                accountUid = accountUid,
                uid = newUid().toString(),
                userUid = userUid,
                jobType = jobType,
                status = JobStatus.CREATED,
                referenceId = referenceId,
                createdAt = now,
                updatedAt = now
            )
        }
    }
}
