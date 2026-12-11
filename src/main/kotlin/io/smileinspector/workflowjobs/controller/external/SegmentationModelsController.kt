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
import io.smileinspector.workflowjobs.service.ModelInvoker
import io.smileinspector.workflowjobs.service.ModelRegistryService
import io.smileinspector.workflowjobs.service.SEGMENTATION_REGISTRY
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.inject.Named

@Controller("/v1/segmentation/models")
@OpenAPIGroup("public", "private")
@PermissionsAllowed(Permission.ALLOW_AI_SEGMENTATION, Permission.ROOT_ADMIN)
@Tag(name = "Segmentation Models")
open class SegmentationModelsController(
    @param:Named(SEGMENTATION_REGISTRY) private val segmentationRegistry: ModelRegistryService,
    private val modelInvoker: ModelInvoker
) {

    @Get
    @Produces(MediaType.APPLICATION_JSON)
    @PermissionsAllowed(
        Permission.ALLOW_AI_SEGMENTATION,
        Permission.ALLOW_AI_ARTICULATION,
        Permission.ROOT_ADMIN
    )
    @Operation(
        summary = "List the models a segmentation job can name",
        description = "Both model ids `POST /v1/segmentation/{id}/start` accepts, in one call. Tell " +
            "them apart by `type`: `occlusal` and `cylindrical`. Omitting an id at start uses the " +
            "entry marked `default` for that type."
    )
    open suspend fun listModels(): HttpResponse<ModelListResponseDto> {
        val models = segmentationRegistry.listModels()
        return HttpResponse.ok(ModelListResponseDto(models = models.map { it.toDto() }))
    }

    @Post("/{modelId}")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(
        summary = "Invoke a segmentation model directly",
        description = "Runs one model on the body you send and returns its answer unchanged — each " +
            "model has its own request and response shape. Inference has no side effect, so a retry " +
            "is safe; the call is bounded by a 30s timeout."
    )
    open suspend fun invokeModel(
        @PathVariable modelId: String,
        @Body payload: Map<String, Any>
    ): HttpResponse<Map<String, Any?>> {
        val model = segmentationRegistry.resolve(modelId)
        return HttpResponse.ok(modelInvoker.invoke(model, payload))
    }
}
