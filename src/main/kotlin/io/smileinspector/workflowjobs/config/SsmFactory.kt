package io.smileinspector.workflowjobs.config

import io.micronaut.context.annotation.Factory
import jakarta.inject.Singleton
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.ssm.SsmAsyncClient

@Factory
class SsmFactory {

    @Singleton
    fun ssmAsyncClient(region: Region, credentialsProvider: AwsCredentialsProvider): SsmAsyncClient =
        SsmAsyncClient.builder()
            .region(region)
            .credentialsProvider(credentialsProvider)
            .build()
}
