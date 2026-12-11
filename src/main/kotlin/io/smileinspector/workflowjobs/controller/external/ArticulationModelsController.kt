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
import io.smileinspector.workflowjobs.model.MODEL_TYPE_OCCLUSAL
import io.smileinspector.workflowjobs.service.ARTICULATION_REGISTRY
import io.smileinspector.workflowjobs.service.ModelInvoker
import io.smileinspector.workflowjobs.service.ModelRegistryService
import io.smileinspector.workflowjobs.service.SEGMENTATION_REGISTRY
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.inject.Named

@Controller("/v1/articulation/models")
@OpenAPIGroup("public", "private")
@PermissionsAllowed(Permission.ALLOW_AI_ARTICULATION, Permission.ROOT_ADMIN)
@Tag(name = "Articulation Models")
open class ArticulationModelsController(
    @param:Named(ARTICULATION_REGISTRY) private val articulationRegistry: ModelRegistryService,
    @param:Named(SEGMENTATION_REGISTRY) private val segmentationRegistry: ModelRegistryService,
    private val modelInvoker: ModelInvoker
) {

    @Get
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "List the models an articulation job can name",
        description = "Both model ids `POST /v1/articulation/{id}/start` accepts, in one call. Tell " +
            "them apart by `type`: `articulation` and `occlusal`. Omitting an id at start uses the " +
            "entry marked `default` for that type."
    )
    open suspend fun listModels(): HttpResponse<ModelListResponseDto> {
        val models = articulationRegistry.listModels() +
            segmentationRegistry.listModels().filter { it.type == MODEL_TYPE_OCCLUSAL }

        return HttpResponse.ok(ModelListResponseDto(models = models.map { it.toDto() }))
    }

    @Post("/{modelId}")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Invoke an articulation model directly",
        description = "Runs one model on the body you send and returns its answer unchanged. " +
            "`type: articulation` ids only. Inference has no side effect, so a retry is safe; the " +
            "call is bounded by a 30s timeout."
    )
    open suspend fun invokeModel(
        @PathVariable modelId: String,
        @Body payload: Map<String, Any>
    ): HttpResponse<Map<String, Any?>> {
        val model = articulationRegistry.resolve(modelId)
        return HttpResponse.ok(modelInvoker.invoke(model, payload))
    }
}
