package io.smileinspector.workflowjobs.client

import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.micronaut.http.client.DefaultHttpClientConfiguration
import io.micronaut.http.client.HttpClient
import io.mockk.every
import io.mockk.mockk
import io.smileinspector.workflowjobs.exception.DentalMeshRateLimitedException
import io.smileinspector.workflowjobs.exception.DentalMeshUnavailableException
import software.amazon.awssdk.services.ssm.SsmAsyncClient
import software.amazon.awssdk.services.ssm.model.GetParameterRequest
import software.amazon.awssdk.services.ssm.model.GetParameterResponse
import software.amazon.awssdk.services.ssm.model.Parameter
import java.net.InetSocketAddress
import java.net.URI
import java.time.Duration
import java.util.concurrent.CompletableFuture

private const val TOKEN = "dm-token"

private val ANSWERS = mapOf(
    "created" to (201 to """{"guid":"created"}"""),
    "taken" to (409 to """{"detail":"GUID already reserved"}"""),
    "invalid" to (
        422 to """{"detail":[{"type":"bool_parsing","loc":["body","metadata","no_airway"],""" +
            """"msg":"Input should be a valid boolean","input":"maybe"},""" +
            """{"type":"enum","loc":["body","order_type"],"msg":"Input should be 'stl_access'","input":"x"}]}"""
    ),
    "partial" to (
        422 to """{"detail":[{"loc":["body","order_type"]},{"msg":"Only a message"},{},"not an object",""" +
            """{"loc":"body","msg":"Location is not a list"},{"loc":["body","files",0],"msg":"Bad file"}]}"""
    ),
    "text-detail" to (422 to """{"detail":"Unprocessable"}"""),
    "not-json" to (422 to "oops"),
    "busy" to (429 to """{"detail":"Too Many Requests"}"""),
    "broken" to (500 to """{"detail":"Internal Server Error"}"""),
    "done" to (
        200 to """{"status":"success","inference_progress":"completed","stl_url":"https://url.dentalmesh.ai/x",""" +
            """"ref_url":"https://url.dentalmesh.ai/r","ref_images_url":null}"""
    )
)

class DentalMeshClientTest : StringSpec() {

    private val tokensSeen = mutableListOf<String?>()
    private val bodiesSeen = mutableListOf<String>()

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/v2/task") { exchange ->
            tokensSeen += exchange.requestHeaders.getFirst("token")
            val body = exchange.requestBody.readAllBytes().decodeToString().also { bodiesSeen += it }
            val guid = body.substringAfter("\"guid\":\"", "").substringBefore('"')
                .ifEmpty { exchange.requestURI.path.substringAfterLast('/') }
            if (guid == "slow") Thread.sleep(1000)
            val (status, answer) = ANSWERS[guid] ?: (404 to """{"detail":"Task not found"}""")

            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, answer.length.toLong())
            exchange.responseBody.use { it.write(answer.toByteArray()) }
        }
        start()
    }

    private val serverUrl = URI.create("http://127.0.0.1:${server.address.port}").toURL()

    private val httpClient = HttpClient.create(serverUrl)

    private fun dentalMeshClient(token: String? = TOKEN, httpClient: HttpClient = this.httpClient): DentalMeshClient {
        val ssm = mockk<SsmAsyncClient> {
            every { getParameter(any<GetParameterRequest>()) } returns if (token == null) {
                CompletableFuture.failedFuture(IllegalStateException("no such parameter"))
            } else {
                CompletableFuture.completedFuture(
                    GetParameterResponse.builder().parameter(Parameter.builder().value(token).build()).build()
                )
            }
        }
        return DentalMeshClient(httpClient, httpClient, ssm, "/test/DENTALMESH_TOKEN", 300)
    }

    init {
        afterSpec {
            httpClient.close()
            server.stop(0)
        }

        "submits with the token and tells an accepted task from one DentalMesh already holds" {
            val client = dentalMeshClient()

            val fields = mapOf("order_type" to "stl_access", "metadata" to mapOf("no_airway" to true))
            client.submit("created", "https://s3/scan.zip", fields) shouldBe true
            bodiesSeen.last() shouldBe
                """{"guid":"created","url":"https://s3/scan.zip","order_type":"stl_access","metadata":{"no_airway":true}}"""
            client.submit("taken", "https://s3/scan.zip", mapOf("guid" to "other", "url" to "https://elsewhere")) shouldBe false
            bodiesSeen.last() shouldBe """{"guid":"taken","url":"https://s3/scan.zip"}"""
            tokensSeen.last() shouldBe TOKEN
        }

        "takes a submit DentalMesh did not answer in time as sent, and a status read the same way as a failure" {
            val impatient = HttpClient.create(
                serverUrl,
                DefaultHttpClientConfiguration().apply { setReadTimeout(Duration.ofMillis(200)) }
            )
            val client = dentalMeshClient(httpClient = impatient)

            try {
                client.submit("slow", "https://s3/scan.zip", emptyMap()) shouldBe true
                shouldThrow<DentalMeshUnavailableException> { client.status("slow") }
            } finally {
                impatient.close()
            }
        }

        "keeps what it can of a refusal with missing or odd fields, and nothing of one it cannot read" {
            val client = dentalMeshClient()

            shouldThrow<IllegalArgumentException> { client.submit("partial", "https://s3/scan.zip", emptyMap()) }
                .message shouldBe "parameters refused: order_type; Only a message; Location is not a list; files.0: Bad file"
            listOf("text-detail", "not-json").forEach { guid ->
                shouldThrow<IllegalArgumentException> { client.submit(guid, "https://s3/scan.zip", emptyMap()) }
                    .message shouldBe "parameters refused: invalid value"
            }
        }

        "turns a refused request into a caller error and the rest into DentalMesh errors" {
            val client = dentalMeshClient()

            shouldThrow<IllegalArgumentException> { client.submit("invalid", "https://s3/scan.zip", emptyMap()) }
                .message shouldBe "parameters refused: metadata.no_airway: Input should be a valid boolean; " +
                "order_type: Input should be 'stl_access'"
            shouldThrow<DentalMeshRateLimitedException> { client.submit("busy", "https://s3/scan.zip", emptyMap()) }
            shouldThrow<DentalMeshUnavailableException> { client.submit("broken", "https://s3/scan.zip", emptyMap()) }
            shouldThrow<DentalMeshRateLimitedException> { client.status("busy") }
        }

        "reads a task, and no task at all" {
            val client = dentalMeshClient()

            val task = client.status("done").shouldNotBeNull()
            task.status shouldBe "success"
            task.results shouldBe mapOf("stl" to "https://url.dentalmesh.ai/x", "report" to "https://url.dentalmesh.ai/r")
            client.status("unknown") shouldBe null
        }

        "sends nothing while the token is not loaded" {
            val calls = tokensSeen.size

            shouldThrow<DentalMeshUnavailableException> { dentalMeshClient(token = null).status("done") }
            tokensSeen.size shouldBe calls
        }
    }
}
