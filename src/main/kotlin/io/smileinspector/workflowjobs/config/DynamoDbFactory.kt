package io.smileinspector.workflowjobs.config

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Property
import jakarta.inject.Singleton
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedAsyncClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient
import java.net.URI

@Factory
class DynamoDbFactory(
    @param:Property(name = "dynamodb.endpoint", defaultValue = "") private val endpoint: String
) {

    @Singleton
    fun dynamoDbEnhancedAsyncClient(
        region: Region,
        credentialsProvider: AwsCredentialsProvider
    ): DynamoDbEnhancedAsyncClient {
        val clientBuilder = DynamoDbAsyncClient.builder()
            .region(region)
            .credentialsProvider(credentialsProvider)

        if (endpoint.isNotBlank()) {
            clientBuilder.endpointOverride(URI.create(endpoint))
        }

        return DynamoDbEnhancedAsyncClient.builder()
            .dynamoDbClient(clientBuilder.build())
            .build()
    }
}
