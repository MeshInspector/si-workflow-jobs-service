package io.smileinspector.workflowjobs.controller

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.workflowjobs.controller.internal.HEALTH_CHECK_PATH
import io.smileinspector.workflowjobs.dto.HealthCheckResponseDto

@MicronautTest(transactional = false, environments = [Environment.TEST])
class HealthCheckControllerTest(@param:Client("/") val client: HttpClient) : StringSpec() {

    init {
        "returns OK to /status" {
            val response = client.toBlocking().exchange("/status", HealthCheckResponseDto::class.java)
            val body = response.body()

            response.status() shouldBe HttpStatus.OK
            body.status shouldBe "UP"
            body.message shouldBe "OK"
            body.application shouldBe "workflow-jobs-service"
        }

        "returns UP to /v1/workflow-jobs/health when the database answers" {
            val response = client.toBlocking().exchange(HEALTH_CHECK_PATH, HealthCheckResponseDto::class.java)

            response.status() shouldBe HttpStatus.OK
            response.body().status shouldBe "UP"
        }

        "returns UP to /v1/workflow-jobs/health with a token the users API does not know" {
            val response = client.toBlocking().exchange(
                HttpRequest.GET<Any>(HEALTH_CHECK_PATH).bearerAuth("status-page-probe"),
                HealthCheckResponseDto::class.java
            )

            response.status() shouldBe HttpStatus.OK
            response.body().status shouldBe "UP"
        }
    }
}
