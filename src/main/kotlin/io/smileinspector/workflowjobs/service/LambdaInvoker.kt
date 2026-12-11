package io.smileinspector.workflowjobs.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.smileinspector.workflowjobs.exception.InferenceFailedException
import jakarta.inject.Singleton
import kotlinx.coroutines.future.await
import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.services.lambda.LambdaAsyncClient
import software.amazon.awssdk.services.lambda.model.InvocationType
import software.amazon.awssdk.services.lambda.model.InvokeRequest
import java.nio.charset.StandardCharsets

private val logger = KotlinLogging.logger {}

private const val ACCEPTED_STATUS_CODE = 202

@Singleton
open class LambdaInvoker(
    private val lambdaAsyncClient: LambdaAsyncClient
) {

    open suspend fun invokeAsync(functionName: String, payload: String) {
        val response = lambdaAsyncClient.invoke(
            InvokeRequest.builder()
                .functionName(functionName)
                .invocationType(InvocationType.EVENT)
                .payload(SdkBytes.fromString(payload, StandardCharsets.UTF_8))
                .build()
        ).await()

        if (response.statusCode() != ACCEPTED_STATUS_CODE) {
            throw InferenceFailedException(
                "Lambda '$functionName' did not accept the event: status=${response.statusCode()}"
            )
        }

        logger.info { "Dispatched async invoke to '$functionName'" }
    }

    open suspend fun invokeSync(functionName: String, payload: String): String {
        val response = lambdaAsyncClient.invoke(
            InvokeRequest.builder()
                .functionName(functionName)
                .invocationType(InvocationType.REQUEST_RESPONSE)
                .payload(SdkBytes.fromString(payload, StandardCharsets.UTF_8))
                .build()
        ).await()

        val body = response.payload()?.asUtf8String().orEmpty()

        if (response.functionError() != null) {
            logger.error { "Lambda '$functionName' returned ${response.functionError()}, ${body.length} bytes" }
            throw InferenceFailedException("Lambda '$functionName' failed: ${response.functionError()}")
        }

        return body
    }
}
