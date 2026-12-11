package io.smileinspector.workflowjobs.controller

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.workflowjobs.auth.apikey.INTERNAL_API_KEY_HEADER
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.segmentation.CreateSegmentationRequestDto
import io.smileinspector.workflowjobs.mock.TEST_INTERNAL_API_KEY
import io.smileinspector.workflowjobs.mock.TEST_TOKEN

/** Single quotes keep the JSON readable; a raw string that ends with a quote breaks parsing. */
private fun json(text: String) = text.replace('\'', '"')

/**
 * Real callers send fields we do not declare: SmileInspector sends `priority`, the `cps` test scripts send
 * `cleanup` and `saveOutput`, and clients and workers written for `cps` send more. None may cause a 400.
 */
@MicronautTest(transactional = false, environments = [Environment.TEST])
class UnknownRequestFieldsTest(@param:Client("/") val client: HttpClient) : StringSpec() {

    private fun post(path: String, body: String, token: String? = null, apiKey: String? = null) =
        client.toBlocking().exchange(
            HttpRequest.POST(path, body)
                .contentType(MediaType.APPLICATION_JSON)
                .let { if (token == null) it else it.bearerAuth(token) }
                .let { if (apiKey == null) it else it.header(INTERNAL_API_KEY_HEADER, apiKey) },
            String::class.java
        )

    private fun createJob(): JobCreatedResponseDto = client.toBlocking().exchange(
        HttpRequest.POST(
            "/v1/segmentation",
            CreateSegmentationRequestDto("CASE-1", listOf(CreateSegmentationRequestDto.FileDto("scans/upper.ply")))
        ).bearerAuth(TEST_TOKEN),
        JobCreatedResponseDto::class.java
    ).body()

    private fun startedJob(): JobCreatedResponseDto {
        val created = createJob()
        post(
            "/v1/segmentation/${created.id}/start",
            json("{'referenceId': 'case-1'}"),
            token = TEST_TOKEN
        )
        return created
    }

    init {
        "ignores unknown fields when creating a job, at both levels" {
            val response = post(
                "/v1/segmentation",
                json(
                    "{'jobType': 'SEGMENTATION', 'tenant': 'acme', 'caseCode': 'CASE-1', " +
                        "'files': [{'path': 'scans/upper.ply', 'checksum': 'abc', 'sizeBytes': 12}]}"
                ),
                token = TEST_TOKEN
            )

            response.status() shouldBe HttpStatus.CREATED
        }

        "ignores the extra fields an old client still sends on start" {
            val created = createJob()

            val response = post(
                "/v1/segmentation/${created.id}/start",
                json(
                    "{'referenceId': 'case-1', 'priority': 'normal', 'cleanup': false, 'saveOutput': false," +
                        "'callback': {'method': 'POST', 'url': 'https://api.dev.example.com/v1/jobs/callback'}," +
                        "'input': {'occlusionDirection': [0.0, 0.0, 1.0]," +
                        "'files': [{'fileId': 'f1', 'jaw': 'upper'}]}}"
                ),
                token = TEST_TOKEN
            )

            response.status() shouldBe HttpStatus.OK
        }

        "ignores the six fields the cps callback carries and this service dropped" {
            val created = startedJob()

            val response = post(
                "/v1/segmentation/${created.id}/callback",
                json(
                    "{'status': 'Completed', 'id': '${created.id}', 'referenceId': 'case-1'," +
                        "'created': '2026-08-13T10:00:00Z', 'updated': '2026-08-13T10:00:05Z'," +
                        "'callback': {'method': 'POST', 'url': 'https://api.dev.example.com/x'}," +
                        "'meta': {'appVersion': '1.4.0', 'engineVersion': 'meshlib-2.9'}," +
                        "'output': [{'id': 'f1', 'name': 'labels.bin', 'downloadUrl': 'https://s3/x'," +
                        "'inputFileId': 'i1', 'content': null}]}"
                ),
                apiKey = TEST_INTERNAL_API_KEY
            )

            response.status() shouldBe HttpStatus.NO_CONTENT
        }

        "ignores unknown fields when the worker reserves output slots" {
            val created = startedJob()

            val response = post(
                "/v1/segmentation/${created.id}/output/presigned-urls",
                json("{'filePaths': ['labels.bin'], 'contentType': 'application/octet-stream'}"),
                apiKey = TEST_INTERNAL_API_KEY
            )

            response.status() shouldBe HttpStatus.CREATED
        }

        "ignores unknown fields in a direct model invocation" {
            val response = post(
                "/v1/segmentation/models/stage1_occlusal_model_v2",
                json("{'image_png_b64': 'iVBORw0KGgo=', 'anything': {'nested': true}}"),
                token = TEST_TOKEN
            )

            response.status() shouldBe HttpStatus.OK
        }
    }
}
