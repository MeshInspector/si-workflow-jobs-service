package io.smileinspector.workflowjobs.mapper

import io.smileinspector.workflowjobs.dto.ModelDto
import io.smileinspector.workflowjobs.model.RegisteredModel

fun RegisteredModel.toDto() = ModelDto(
    id = modelId,
    type = type,
    name = name,
    description = description,
    deprecated = deprecated,
    default = default
)
