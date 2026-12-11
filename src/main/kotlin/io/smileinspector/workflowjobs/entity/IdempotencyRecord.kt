package io.smileinspector.workflowjobs.entity

import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbAttribute
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbIgnore
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey
import java.time.Duration
import java.time.Instant
import java.util.UUID

// Not a real HTTP status, so it can mean "still running".
const val IN_FLIGHT_STATUS_CODE = 0

@DynamoDbBean
data class IdempotencyRecord(
    @get:DynamoDbPartitionKey
    @get:DynamoDbAttribute("pk")
    var pk: String = "",

    @get:DynamoDbAttribute("requestFingerprint")
    var requestFingerprint: String = "",

    /** Token of the current key owner. Every write after `claim` checks it is still the same. */
    @get:DynamoDbAttribute("claimToken")
    var claimToken: String = "",

    @get:DynamoDbAttribute("statusCode")
    var statusCode: Int = IN_FLIGHT_STATUS_CODE,

    @get:DynamoDbAttribute("responseBody")
    var responseBody: String? = null,

    @get:DynamoDbAttribute("createdAt")
    var createdAt: String = "",

    @get:DynamoDbAttribute("expiresAt")
    var expiresAt: Long = 0
) {

    @get:DynamoDbIgnore
    val inFlight: Boolean
        get() = statusCode == IN_FLIGHT_STATUS_CODE

    companion object {
        fun key(scope: String, idempotencyKey: String): String = "$scope#$idempotencyKey"

        fun claim(
            scope: String,
            idempotencyKey: String,
            requestFingerprint: String,
            leaseDuration: Duration
        ): IdempotencyRecord {
            val now = Instant.now()

            return IdempotencyRecord(
                pk = key(scope, idempotencyKey),
                requestFingerprint = requestFingerprint,
                claimToken = UUID.randomUUID().toString(),
                statusCode = IN_FLIGHT_STATUS_CODE,
                createdAt = now.toString(),
                expiresAt = now.plus(leaseDuration).epochSecond
            )
        }
    }
}
