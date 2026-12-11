package io.smileinspector.workflowjobs.repository

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Property
import io.smileinspector.workflowjobs.entity.JobFile
import io.smileinspector.workflowjobs.model.JobFileKind
import jakarta.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.future.await
import kotlinx.coroutines.reactive.awaitFirstOrNull
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbAsyncTable
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedAsyncClient
import software.amazon.awssdk.enhanced.dynamodb.Key
import software.amazon.awssdk.enhanced.dynamodb.TableSchema
import software.amazon.awssdk.enhanced.dynamodb.model.QueryConditional

private val logger = KotlinLogging.logger {}

@Singleton
class JobFileRepository(
    ddbEnhancedAsyncClient: DynamoDbEnhancedAsyncClient,
    @Property(name = "dynamodb.job-files-table-name") tableName: String
) {

    private val table: DynamoDbAsyncTable<JobFile> = ddbEnhancedAsyncClient
        .table(tableName, TableSchema.fromBean(JobFile::class.java))

    /** `PutItem`, not `BatchWriteItem`: a batch returns 200 even when some items were not written. */
    suspend fun saveAll(files: List<JobFile>): List<JobFile> = coroutineScope {
        if (files.isNotEmpty()) {
            logger.debug { "Saving ${files.size} files of job ${files.first().jobUid}" }
            files.map { async { table.putItem(it).await() } }.awaitAll()
        }

        files
    }

    suspend fun findByJobUid(jobUid: String): List<JobFile> {
        logger.debug { "Finding files of job $jobUid" }

        val queryConditional = QueryConditional.keyEqualTo(
            Key.builder().partitionValue(jobUid).build()
        )

        val page = table.query(queryConditional).awaitFirstOrNull() ?: return emptyList()
        return page.items()
    }

    suspend fun findByJobUidAndKind(jobUid: String, kind: JobFileKind): List<JobFile> =
        findByJobUid(jobUid).filter { it.kind == kind }
}
