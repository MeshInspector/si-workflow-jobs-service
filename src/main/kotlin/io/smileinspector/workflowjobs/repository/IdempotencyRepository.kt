package io.smileinspector.workflowjobs.repository

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Property
import io.smileinspector.workflowjobs.entity.IdempotencyRecord
import jakarta.inject.Singleton
import kotlinx.coroutines.future.await
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbAsyncTable
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedAsyncClient
import software.amazon.awssdk.enhanced.dynamodb.Expression
import software.amazon.awssdk.enhanced.dynamodb.Key
import software.amazon.awssdk.enhanced.dynamodb.TableSchema
import software.amazon.awssdk.enhanced.dynamodb.model.DeleteItemEnhancedRequest
import software.amazon.awssdk.enhanced.dynamodb.model.PutItemEnhancedRequest
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import java.time.Duration
import java.time.Instant

private val logger = KotlinLogging.logger {}

@Singleton
class IdempotencyRepository(
    ddbEnhancedAsyncClient: DynamoDbEnhancedAsyncClient,
    @Property(name = "dynamodb.idempotency-table-name")
    tableName: String
) {

    private val table: DynamoDbAsyncTable<IdempotencyRecord> = ddbEnhancedAsyncClient
        .table(tableName, TableSchema.fromBean(IdempotencyRecord::class.java))

    /**
     * True if this call now owns the key. An expired record counts as free:
     * DynamoDB can delete expired items up to 48 hours late.
     */
    suspend fun claim(record: IdempotencyRecord): Boolean = conditionally(onRejected = { false }) {
        val request = PutItemEnhancedRequest.builder(IdempotencyRecord::class.java)
            .item(record)
            .conditionExpression(
                Expression.builder()
                    .expression("attribute_not_exists(pk) OR expiresAt < :now")
                    .putExpressionValue(":now", AttributeValue.fromN(Instant.now().epochSecond.toString()))
                    .build()
            )
            .build()

        table.putItem(request).await()
        true
    }

    suspend fun find(pk: String): IdempotencyRecord? =
        table.getItem(Key.builder().partitionValue(pk).build()).await()

    /** Saves the answer and replaces the short claim TTL with the long answer TTL. */
    suspend fun complete(
        record: IdempotencyRecord,
        statusCode: Int,
        responseBody: String?,
        ttl: Duration
    ): Boolean = conditionally(onRejected = { rejected(record.pk, "store the answer") }) {
        record.statusCode = statusCode
        record.responseBody = responseBody
        record.expiresAt = Instant.now().plus(ttl).epochSecond

        val request = PutItemEnhancedRequest.builder(IdempotencyRecord::class.java)
            .item(record)
            .conditionExpression(stillOurs(record.claimToken))
            .build()

        table.putItem(request).await()
        true
    }

    suspend fun release(pk: String, claimToken: String): Boolean =
        conditionally(onRejected = { rejected(pk, "release the claim") }) {
            val request = DeleteItemEnhancedRequest.builder()
                .key(Key.builder().partitionValue(pk).build())
                .conditionExpression(stillOurs(claimToken))
                .build()

            table.deleteItem(request).await()
            true
        }

    /** After the key moves to a new owner, the old owner must not overwrite or delete it. */
    private fun stillOurs(claimToken: String): Expression = Expression.builder()
        .expression("claimToken = :claimToken")
        .putExpressionValue(":claimToken", AttributeValue.fromS(claimToken))
        .build()

    private fun rejected(pk: String, what: String): Boolean {
        logger.info { "Could not $what on $pk: the key is held by someone else now" }
        return false
    }
}
