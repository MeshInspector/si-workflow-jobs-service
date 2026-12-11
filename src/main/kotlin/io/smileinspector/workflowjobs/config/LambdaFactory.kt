package io.smileinspector.workflowjobs.config

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Property
import jakarta.inject.Singleton
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.lambda.LambdaAsyncClient
import java.time.Duration

@Factory
class LambdaFactory(
    @param:Property(name = "lambda.api-call-timeout-seconds") private val apiCallTimeoutSeconds: Long
) {

    @Singleton
    fun lambdaAsyncClient(
        region: Region,
        credentialsProvider: AwsCredentialsProvider
    ): LambdaAsyncClient = LambdaAsyncClient.builder()
        .region(region)
        .credentialsProvider(credentialsProvider)
        .overrideConfiguration(
            ClientOverrideConfiguration.builder()
                .apiCallTimeout(Duration.ofSeconds(apiCallTimeoutSeconds))
                .retryStrategy(AwsRetryStrategy.doNotRetry())
                .build()
        )
        .build()
}
