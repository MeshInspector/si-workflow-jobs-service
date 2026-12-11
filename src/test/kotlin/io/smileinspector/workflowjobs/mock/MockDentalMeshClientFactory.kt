package io.smileinspector.workflowjobs.mock

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Replaces
import io.mockk.coEvery
import io.mockk.mockk
import io.smileinspector.workflowjobs.client.DentalMeshClient
import io.smileinspector.workflowjobs.client.dto.DentalMeshTaskDto
import jakarta.inject.Singleton

@Factory
class MockDentalMeshClientFactory {

    @Singleton
    @Replaces(DentalMeshClient::class)
    fun mockDentalMeshClient(): DentalMeshClient = mockk<DentalMeshClient> {
        resetToDefaults()
    }
}

fun DentalMeshClient.resetToDefaults() {
    val client = this
    coEvery { client.submit(any(), any(), any()) } returns true
    coEvery { client.status(any()) } returns DentalMeshTaskDto(status = "pending")
}
