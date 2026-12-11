package io.smileinspector.workflowjobs.service

import jakarta.inject.Singleton
import kotlinx.coroutines.future.await
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

@Singleton
open class PresignedUploader {

    private val client = HttpClient.newHttpClient()

    open suspend fun put(url: String, body: ByteArray) {
        val request = HttpRequest.newBuilder(URI.create(url)).PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build()
        val status = client.sendAsync(request, HttpResponse.BodyHandlers.discarding()).await().statusCode()
        check(status < 300) { "Upload answered $status" }
    }
}
