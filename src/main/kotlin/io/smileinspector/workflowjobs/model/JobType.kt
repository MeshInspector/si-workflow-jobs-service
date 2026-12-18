package io.smileinspector.workflowjobs.model

import io.smileinspector.workflowjobs.auth.permission.Permission

/** `route` is also the job folder name in the case; `meteredAction` is what CMS charges for a Completed job. */
enum class JobType(
    val value: String,
    val route: String,
    val permission: String,
    val meteredAction: String
) {
    SEGMENTATION("SEGMENTATION", "segmentation", Permission.ALLOW_AI_SEGMENTATION, "AI_SEGMENTATION"),
    ARTICULATION("ARTICULATION", "articulation", Permission.ALLOW_AI_ARTICULATION, "AI_ARTICULATION"),
    CBCT_SEGMENTATION(
        "CBCT_SEGMENTATION", "cbct-segmentation", Permission.ALLOW_AI_CBCT_SEGMENTATION, "AI_CBCT_SEGMENTATION"
    ),

    MODEL_PREPARATION(
        "MODEL_PREPARATION", "model-preparation", Permission.ALLOW_MODEL_PREPARATION, "MODEL_PREPARATION"
    ),

    FINAL_POSITION("FINAL_POSITION", "final-position", Permission.ALLOW_AI_FINAL_POSITION, "AI_FINAL_POSITION")
}

const val MODEL_TYPE_OCCLUSAL = "occlusal"
const val MODEL_TYPE_CYLINDRICAL = "cylindrical"
const val MODEL_TYPE_ARTICULATION = "articulation"
const val MODEL_TYPE_FINAL_POSITION = "final_position"
