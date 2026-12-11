package io.smileinspector.workflowjobs.config

import org.testcontainers.containers.localstack.LocalStackContainer
import org.testcontainers.utility.DockerImageName
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition
import software.amazon.awssdk.services.dynamodb.model.BillingMode
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest
import software.amazon.awssdk.services.dynamodb.model.GlobalSecondaryIndex
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement
import software.amazon.awssdk.services.dynamodb.model.KeyType
import software.amazon.awssdk.services.dynamodb.model.Projection
import software.amazon.awssdk.services.dynamodb.model.ProjectionType
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType
import java.net.URI
import java.time.Duration

private const val LOCALSTACK_IMAGE = "localstack/localstack:4.14.0"
private const val JOBS_TABLE_NAME = "workflow-jobs-test"
private const val IDEMPOTENCY_TABLE_NAME = "workflow-jobs-idempotency-test"
private const val JOB_FILES_TABLE_NAME = "workflow-job-files-test"

class DynamoDbTestContainer {

    private val container: LocalStackContainer by lazy {
        LocalStackContainer(DockerImageName.parse(LOCALSTACK_IMAGE))
            .withServices(LocalStackContainer.Service.DYNAMODB)
            .withStartupTimeout(Duration.ofMinutes(2))
    }

    fun start() {
        if (!container.isRunning) {
            container.start()
        }

        val endpoint = "http://${container.host}:${container.getMappedPort(4566)}"
        System.setProperty("dynamodb.endpoint", endpoint)
        System.setProperty("dynamodb.jobs-table-name", JOBS_TABLE_NAME)
        System.setProperty("dynamodb.idempotency-table-name", IDEMPOTENCY_TABLE_NAME)
        System.setProperty("dynamodb.job-files-table-name", JOB_FILES_TABLE_NAME)
        System.setProperty("aws.region", container.region)
        System.setProperty("aws.access-key", container.accessKey)
        System.setProperty("aws.secret-key", container.secretKey)

        createTables(endpoint)
    }

    private fun createTables(endpoint: String) {
        DynamoDbClient.builder()
            .region(Region.of(container.region))
            .endpointOverride(URI.create(endpoint))
            .credentialsProvider(
                StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(container.accessKey, container.secretKey)
                )
            )
            .build()
            .use { client ->
                val stringAttribute = { name: String ->
                    AttributeDefinition.builder().attributeName(name).attributeType(ScalarAttributeType.S).build()
                }

                val jobsTable = CreateTableRequest.builder()
                    .tableName(JOBS_TABLE_NAME)
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(
                        stringAttribute("accountUid"),
                        stringAttribute("uid"),
                        stringAttribute("accountUserUid"),
                        stringAttribute("pollerName"),
                        stringAttribute("accountCaseCode")
                    )
                    .keySchema(
                        KeySchemaElement.builder().attributeName("accountUid").keyType(KeyType.HASH).build(),
                        KeySchemaElement.builder().attributeName("uid").keyType(KeyType.RANGE).build()
                    )
                    .globalSecondaryIndexes(
                        gsi("uid-index", "uid", null),
                        gsi("account-user-index", "accountUserUid", "uid"),
                        gsi("poller-index", "pollerName", "uid"),
                        gsi("account-case-index", "accountCaseCode", "uid")
                    )
                    .build()

                val idempotencyTable = CreateTableRequest.builder()
                    .tableName(IDEMPOTENCY_TABLE_NAME)
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(stringAttribute("pk"))
                    .keySchema(
                        KeySchemaElement.builder().attributeName("pk").keyType(KeyType.HASH).build()
                    )
                    .build()

                val jobFilesTable = CreateTableRequest.builder()
                    .tableName(JOB_FILES_TABLE_NAME)
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(
                        stringAttribute("jobUid"),
                        stringAttribute("uid")
                    )
                    .keySchema(
                        KeySchemaElement.builder().attributeName("jobUid").keyType(KeyType.HASH).build(),
                        KeySchemaElement.builder().attributeName("uid").keyType(KeyType.RANGE).build()
                    )
                    .build()

                listOf(jobsTable, idempotencyTable, jobFilesTable).forEach { request ->
                    runCatching { client.createTable(request) }
                        .onFailure { if (it !is ResourceInUseException) throw it }
                }
            }
    }

    private fun gsi(name: String, hashKey: String, rangeKey: String?): GlobalSecondaryIndex {
        val keySchema = mutableListOf(
            KeySchemaElement.builder().attributeName(hashKey).keyType(KeyType.HASH).build()
        )
        if (rangeKey != null) {
            keySchema += KeySchemaElement.builder().attributeName(rangeKey).keyType(KeyType.RANGE).build()
        }

        return GlobalSecondaryIndex.builder()
            .indexName(name)
            .keySchema(keySchema)
            .projection(Projection.builder().projectionType(ProjectionType.ALL).build())
            .build()
    }
}
