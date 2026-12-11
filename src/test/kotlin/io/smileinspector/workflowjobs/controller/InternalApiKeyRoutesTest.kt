package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.workflowjobs.auth.apikey.INTERNAL_API_KEY_HEADER
import io.smileinspector.workflowjobs.dto.JobCallbackDto
import io.smileinspector.workflowjobs.dto.OutputUrlsRequestDto

private const val JOB = "00000000-0000-7000-8000-000000000001"

@MicronautTest(transactional = false, environments = [Environment.TEST])
class InternalApiKeyRoutesTest(@param:Client("/") val client: HttpClient) : StringSpec({

    val routes = listOf("segmentation", "articulation", "cbct-segmentation").flatMap { type ->
        listOf(
            "/v1/$type/$JOB/callback" to JobCallbackDto("Completed"),
            "/v1/$type/$JOB/output/presigned-urls" to OutputUrlsRequestDto(listOf("x.bin"))
        )
    }

    "answers 401 without the key, however the path is spelled" {
        routes.forEach { (path, body) ->
            listOf(path, "$path/").forEach { spelling ->
                shouldThrow<HttpClientResponseException> {
                    client.toBlocking().exchange(HttpRequest.POST(spelling, body), String::class.java)
                }.status shouldBe HttpStatus.UNAUTHORIZED

                shouldThrow<HttpClientResponseException> {
                    client.toBlocking().exchange(
                        HttpRequest.POST(spelling, body).header(INTERNAL_API_KEY_HEADER, "wrong-key"),
                        String::class.java
                    )
                }.status shouldBe HttpStatus.UNAUTHORIZED
            }
        }
    }
})
