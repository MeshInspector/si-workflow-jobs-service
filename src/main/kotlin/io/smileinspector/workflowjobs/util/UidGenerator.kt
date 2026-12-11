package io.smileinspector.workflowjobs.util

import com.fasterxml.uuid.Generators
import java.util.UUID

private val uuidV7Generator = Generators.timeBasedEpochGenerator()

/** UUIDv7: the string form sorts chronologically. */
fun newUid(): UUID = uuidV7Generator.generate()
