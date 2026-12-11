package io.smileinspector.workflowjobs.config

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Property
import jakarta.inject.Singleton
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.regions.Region

@Factory
class AwsFactory(
    @param:Property(name = "aws.region") private val regionName: String
) {

    @Singleton
    fun awsCredentialsProvider(): AwsCredentialsProvider = DefaultCredentialsProvider.builder().build()

    @Singleton
    fun region(): Region = Region.of(regionName)
}
