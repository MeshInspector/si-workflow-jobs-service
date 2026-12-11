package io.smileinspector.workflowjobs.repository

import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException
import java.util.concurrent.CompletionException

/** The async client wraps a failed condition in `CompletionException`; this unwraps it. */
internal suspend fun <T> conditionally(
    onRejected: (ConditionalCheckFailedException) -> T,
    write: suspend () -> T
): T = try {
    write()
} catch (exception: Exception) {
    val cause = (exception as? CompletionException)?.cause ?: exception
    if (cause !is ConditionalCheckFailedException) throw exception

    onRejected(cause)
}
