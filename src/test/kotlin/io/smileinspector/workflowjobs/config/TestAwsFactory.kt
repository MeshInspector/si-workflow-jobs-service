package io.smileinspector.workflowjobs.config

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Replaces
import jakarta.inject.Singleton
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region

@Factory
class TestAwsFactory(
    @param:Property(name = "aws.region", defaultValue = "us-east-1") private val regionName: String,
    @param:Property(name = "aws.access-key", defaultValue = "test") private val accessKey: String,
    @param:Property(name = "aws.secret-key", defaultValue = "test") private val secretKey: String
) {

    @Singleton
    @Replaces(AwsCredentialsProvider::class)
    fun credentialsProvider(): AwsCredentialsProvider = StaticCredentialsProvider.create(
        AwsBasicCredentials.create(accessKey, secretKey)
    )

    @Singleton
    @Replaces(Region::class)
    fun region(): Region = Region.of(regionName)
}
