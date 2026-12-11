package io.smileinspector.workflowjobs.client

import com.sun.net.httpserver.HttpServer
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.micronaut.context.ApplicationContext
import io.smileinspector.workflowjobs.client.dto.CaseFilePathsDto
import io.smileinspector.workflowjobs.mock.REAL_CMS_CLIENT_ENV
import java.net.InetSocketAddress

class CmsApiClientTest : StringSpec() {

    private val queriesSeen = mutableListOf<String>()

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/v1/cases") { exchange ->
            queriesSeen += "${exchange.requestURI.path.substringAfterLast("/CASE-1/")}?${exchange.requestURI.query}"
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, 2)
            exchange.responseBody.use { it.write("[]".toByteArray()) }
        }
        start()
    }

    private val context = ApplicationContext.run(
        mapOf("micronaut.http.services.cms-api.urls" to "http://127.0.0.1:${server.address.port}"),
        "test",
        REAL_CMS_CLIENT_ENV
    )

    private val client = context.getBean(CmsApiClient::class.java)

    init {
        afterSpec {
            context.close()
            server.stop(0)
        }

        "asks CMS for a case's links with or without the mirror" {
            val paths = CaseFilePathsDto(listOf("a.stl"))

            client.downloadUrls("Bearer t", "CASE-1", paths, skipMirror = true)
            client.downloadUrls("Bearer t", "CASE-1", paths, skipMirror = false)
            client.uploadUrls("Bearer t", "CASE-1", paths, skipMirror = true)
            client.uploadUrls("Bearer t", "CASE-1", paths, skipMirror = false)

            queriesSeen shouldContainExactly listOf(
                "files/download-url?ignoreLock=true&skipMirror=true",
                "files/download-url?ignoreLock=true&skipMirror=false",
                "uploads/presigned-urls?ignoreLock=true&skipMirror=true",
                "uploads/presigned-urls?ignoreLock=true&skipMirror=false"
            )
        }
    }
}
