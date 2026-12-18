package io.smileinspector.workflowjobs.controller.external

import io.micronaut.http.HttpResponse
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.PathVariable
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.Produces
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.smileinspector.workflowjobs.auth.annotation.PermissionsAllowed
import io.smileinspector.workflowjobs.auth.permission.Permission
import io.smileinspector.workflowjobs.dto.ModelListResponseDto
import io.smileinspector.workflowjobs.mapper.toDto
import io.smileinspector.workflowjobs.service.FINAL_POSITION_REGISTRY
import io.smileinspector.workflowjobs.service.ModelInvoker
import io.smileinspector.workflowjobs.service.ModelRegistryService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.inject.Named

@Controller("/v1/final-position/models")
@OpenAPIGroup("public", "private")
@PermissionsAllowed(Permission.ALLOW_AI_FINAL_POSITION, Permission.ROOT_ADMIN)
@Tag(name = "Final Position Models")
open class FinalPositionModelsController(
    @param:Named(FINAL_POSITION_REGISTRY) private val finalPositionRegistry: ModelRegistryService,
    private val modelInvoker: ModelInvoker
) {

    @Get
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "List the models a final position job can name",
        description = "The ids `POST /v1/final-position/{id}/start` accepts as `modelId`. Omitting it at start " +
            "uses the entry marked `default`."
    )
    open suspend fun listModels(): HttpResponse<ModelListResponseDto> {
        val models = finalPositionRegistry.listModels()
        return HttpResponse.ok(ModelListResponseDto(models = models.map { it.toDto() }))
    }

    @Post("/{modelId}")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Invoke a final position model directly",
        description = "Runs one model on the body you send and returns its answer unchanged. Inference has no " +
            "side effect, so a retry is safe; the call is bounded by a 30s timeout."
    )
    open suspend fun invokeModel(
        @PathVariable modelId: String,
        @Body payload: Map<String, Any>
    ): HttpResponse<Map<String, Any?>> {
        val model = finalPositionRegistry.resolve(modelId)
        return HttpResponse.ok(modelInvoker.invoke(model, payload))
    }
}
