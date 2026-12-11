package io.smileinspector.workflowjobs.config

import io.micronaut.openapi.annotation.OpenAPIGroupInfo
import io.swagger.v3.oas.annotations.OpenAPIDefinition
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType
import io.swagger.v3.oas.annotations.info.Info
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.security.SecurityScheme
import io.swagger.v3.oas.annotations.tags.Tag
import io.smileinspector.workflowjobs.auth.apikey.INTERNAL_API_KEY_HEADER

private const val API_TITLE = "Workflow Jobs Service API"
private const val API_VERSION = "1.0.0"
private const val API_DESCRIPTION =
    "The Workflow Jobs Service API exposes the AI model registry and the asynchronous jobs that run " +
        "SmileInspector ML workflows (segmentation, articulation, CBCT segmentation)."

@OpenAPIDefinition(
    info = Info(title = API_TITLE, version = API_VERSION, description = API_DESCRIPTION),
    security = [SecurityRequirement(name = "BearerAuth")]
)
@SecurityScheme(
    name = "BearerAuth",
    type = SecuritySchemeType.HTTP,
    scheme = "bearer",
    bearerFormat = "JWT"
)
@SecurityScheme(
    name = "InternalApiKey",
    type = SecuritySchemeType.APIKEY,
    paramName = INTERNAL_API_KEY_HEADER,
    `in` = SecuritySchemeIn.HEADER
)
@OpenAPIGroupInfo(
    names = ["public"],
    info = OpenAPIDefinition(
        info = Info(title = API_TITLE, version = API_VERSION, description = API_DESCRIPTION),
        security = [SecurityRequirement(name = "BearerAuth")],
        tags = [
            Tag(name = "Segmentation Models", description = "Segmentation models available for workflow jobs"),
            Tag(name = "Articulation Models", description = "Articulation models available for workflow jobs")
        ]
    )
)
@OpenAPIGroupInfo(
    names = ["private"],
    info = OpenAPIDefinition(
        info = Info(title = "$API_TITLE (Private)", version = API_VERSION, description = API_DESCRIPTION),
        security = [SecurityRequirement(name = "BearerAuth")],
        tags = [
            Tag(name = "Segmentation Models", description = "Segmentation models available for workflow jobs"),
            Tag(name = "Articulation Models", description = "Articulation models available for workflow jobs")
        ]
    )
)
class OpenApiDefinition
