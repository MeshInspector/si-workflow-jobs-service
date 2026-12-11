package io.smileinspector.workflowjobs.entity

import io.smileinspector.workflowjobs.model.JobFileKind
import io.smileinspector.workflowjobs.util.newUid
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbAttribute
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSortKey
import java.time.Instant

@DynamoDbBean
data class JobFile(
    @get:DynamoDbPartitionKey
    @get:DynamoDbAttribute("jobUid")
    var jobUid: String = "",

    @get:DynamoDbSortKey
    @get:DynamoDbAttribute("uid")
    var uid: String = "",

    @get:DynamoDbAttribute("accountUid")
    var accountUid: String = "",

    @get:DynamoDbAttribute("kind")
    var kind: JobFileKind = JobFileKind.INPUT,

    /** The file's path in the job's CMS case. */
    @get:DynamoDbAttribute("path")
    var path: String = "",

    @get:DynamoDbAttribute("referenceId")
    var referenceId: String? = null,

    /** `upper` or `lower`, articulation only */
    @get:DynamoDbAttribute("role")
    var role: String? = null,

    /** vector3 [0.0, 0.0, 0.0] */
    @get:DynamoDbAttribute("occlusalDirection")
    var occlusalDirection: List<Double>? = null,

    @get:DynamoDbAttribute("createdAt")
    var createdAt: String = ""
) {
    companion object {
        fun create(
            jobUid: String,
            accountUid: String,
            kind: JobFileKind,
            path: String,
            referenceId: String? = null,
            role: String? = null,
            occlusalDirection: List<Double>? = null
        ) = JobFile(
            jobUid = jobUid,
            uid = newUid().toString(),
            accountUid = accountUid,
            kind = kind,
            path = path,
            referenceId = referenceId,
            role = role,
            occlusalDirection = occlusalDirection,
            createdAt = Instant.now().toString()
        )
    }
}
