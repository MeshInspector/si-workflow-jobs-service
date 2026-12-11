package io.smileinspector.workflowjobs.repository

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Property
import io.smileinspector.workflowjobs.entity.ACCOUNT_CASE_IDX
import io.smileinspector.workflowjobs.entity.ACCOUNT_USER_IDX
import io.smileinspector.workflowjobs.entity.POLLER_IDX
import io.smileinspector.workflowjobs.entity.UID_IDX
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.entity.accountCaseKey
import io.smileinspector.workflowjobs.entity.accountUserKey
import io.smileinspector.workflowjobs.exception.JobConcurrentlyModifiedException
import jakarta.inject.Singleton
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.future.await
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactive.awaitFirstOrNull
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbAsyncTable
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedAsyncClient
import software.amazon.awssdk.enhanced.dynamodb.Key
import software.amazon.awssdk.enhanced.dynamodb.TableSchema
import software.amazon.awssdk.enhanced.dynamodb.model.GetItemEnhancedRequest
import software.amazon.awssdk.enhanced.dynamodb.model.QueryConditional
import software.amazon.awssdk.enhanced.dynamodb.model.QueryEnhancedRequest
import java.time.Instant

private val logger = KotlinLogging.logger {}

private const val HEALTH_CHECK_KEY = "health-check"

private const val QUERY_PAGE_SIZE = 100

@Singleton
class WorkflowJobRepository(
    ddbEnhancedAsyncClient: DynamoDbEnhancedAsyncClient,
    @Property(name = "dynamodb.jobs-table-name") tableName: String
) {

    private val table: DynamoDbAsyncTable<WorkflowJob> = ddbEnhancedAsyncClient
        .table(tableName, TableSchema.fromBean(WorkflowJob::class.java))

    suspend fun ping() {
        table.getItem(Key.builder().partitionValue(HEALTH_CHECK_KEY).sortValue(HEALTH_CHECK_KEY).build()).await()
    }

    /**
     * Checks `version`. The SDK does not write the new version back, so read the job again before the next save.
     * Throws if someone else saved the job first.
     */
    suspend fun save(job: WorkflowJob): WorkflowJob {
        logger.debug { "Saving job: ${job.uid}" }
        job.updatedAt = Instant.now().toString()

        return conditionally(
            onRejected = { throw JobConcurrentlyModifiedException("Job ${job.uid} was modified concurrently", it) }
        ) {
            table.putItem(job).await()
            job
        }
    }

    suspend fun findByAccountUidAndUid(accountUid: String, uid: String): WorkflowJob? {
        logger.debug { "Finding job by accountUid: $accountUid and uid: $uid" }

        val key = Key.builder()
            .partitionValue(accountUid)
            .sortValue(uid)
            .build()

        // Consistent read: callers read a job right after saving it, and an old copy would fail the next save.
        return table.getItem(GetItemEnhancedRequest.builder().key(key).consistentRead(true).build()).await()
    }

    suspend fun findOneByUid(uid: String): WorkflowJob? {
        logger.debug { "Finding job by uid: $uid" }

        val queryConditional = QueryConditional.keyEqualTo(
            Key.builder().partitionValue(uid).build()
        )

        val page = table.index(UID_IDX).query(queryConditional).awaitFirstOrNull() ?: return null
        return page.items().firstOrNull()
    }

    suspend fun findPolling(pollerName: String): List<WorkflowJob> {
        val queryConditional = QueryConditional.keyEqualTo(Key.builder().partitionValue(pollerName).build())

        return table.index(POLLER_IDX).query(queryConditional).asFlow().toList().flatMap { it.items() }
    }

    fun findByAccount(accountUid: String, userUid: String?, caseCode: String?, beforeUid: String?): Flow<WorkflowJob> {
        val (indexName, partition) = when {
            caseCode != null -> ACCOUNT_CASE_IDX to accountCaseKey(accountUid, caseCode)
            userUid != null -> ACCOUNT_USER_IDX to accountUserKey(accountUid, userUid)
            else -> null to accountUid
        }
        val condition = if (beforeUid == null) {
            QueryConditional.keyEqualTo(Key.builder().partitionValue(partition).build())
        } else {
            QueryConditional.sortLessThan(Key.builder().partitionValue(partition).sortValue(beforeUid).build())
        }
        val request = QueryEnhancedRequest.builder()
            .queryConditional(condition)
            .scanIndexForward(false) // uid is a UUIDv7, so descending means newest first
            .limit(QUERY_PAGE_SIZE)
            .build()

        val pages = if (indexName == null) table.query(request) else table.index(indexName).query(request)
        return pages.asFlow()
            .buffer(Channel.RENDEZVOUS)
            .transform { page -> page.items().forEach { emit(it) } }
            .filter { userUid == null || it.userUid == userUid }
    }

    suspend fun delete(accountUid: String, uid: String) {
        logger.debug { "Deleting job by accountUid: $accountUid and uid: $uid" }

        val key = Key.builder()
            .partitionValue(accountUid)
            .sortValue(uid)
            .build()

        table.deleteItem(key).await()
    }
}
