package io.smileinspector.workflowjobs.dto

const val METADATA_DESCRIPTION =
    "Optional. Parameters for the worker, handed over as they arrived: the case parameters of its " +
        "task.json, whose meaning belongs to the worker and not to this API - `method`, `postprocess` " +
        "and whatever a newer worker learns to read. What this API types - the files, their roles and " +
        "directions, the model ids - is not repeated here. The worker lays it over its own defaults " +
        "field by field. A JSON object; it travels to the worker with the rest of the job, and a start " +
        "that does not fit that event is refused with 400."
