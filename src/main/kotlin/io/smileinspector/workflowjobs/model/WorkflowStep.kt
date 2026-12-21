package io.smileinspector.workflowjobs.model

import io.micronaut.serde.annotation.Serdeable

// The steps SmileInspector can take by itself, named as its WorkflowType: they go into its task.json as they are.
// Declared in the order a run takes them.
@Serdeable
enum class WorkflowStep {
    Segmentation,
    Articulation,
    MatchTeeth,
    RealGingiva,
    FinalPos,
    Staging,
    Attachments
}
