package io.smileinspector.workflowjobs.config

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.micronaut.context.ApplicationContext
import io.micronaut.context.env.Environment
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import software.amazon.awssdk.services.lambda.LambdaAsyncClient
import software.amazon.awssdk.services.ssm.SsmAsyncClient

/**
 * `micronaut-aws-sdk-v2` adds its own async client for every AWS SDK, so each factory here has a second
 * candidate. Other tests mock these clients, so an ambiguous injection would only show up after deploy.
 */
@MicronautTest(transactional = false, environments = [Environment.TEST])
class AwsClientBeansTest(private val applicationContext: ApplicationContext) : StringSpec({

    "leaves exactly one SsmAsyncClient in the context" {
        applicationContext.getBeanDefinitions(SsmAsyncClient::class.java) shouldHaveSize 1
        applicationContext.getBean(SsmAsyncClient::class.java).shouldNotBeNull()
    }

    "leaves exactly one LambdaAsyncClient in the context" {
        applicationContext.getBeanDefinitions(LambdaAsyncClient::class.java) shouldHaveSize 1
        applicationContext.getBean(LambdaAsyncClient::class.java).shouldNotBeNull()
    }
})
