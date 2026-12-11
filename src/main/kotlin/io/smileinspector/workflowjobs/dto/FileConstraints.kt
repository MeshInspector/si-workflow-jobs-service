package io.smileinspector.workflowjobs.dto

const val MAX_FILES_PER_JOB = 64
const val MAX_FILE_NAME_LENGTH = 256

const val MAX_REFERENCE_ID_LENGTH = 256

/** no path separators, no traversal, no control characters */
const val SAFE_FILE_NAME = "^(?!.*\\.\\.)[^/\\\\\\x00-\\x1F]+$"

/** a leading '/', '..' and backslashes are not allowed */
const val SAFE_FILE_PATH = "^(?!.*\\.\\.)(?!/)[^\\\\\\x00-\\x1F]+$"

private val SAFE_FILE_PATH_REGEX = Regex(SAFE_FILE_PATH)

fun String.isSafeFilePath() = isNotBlank() && length <= MAX_FILE_NAME_LENGTH && SAFE_FILE_PATH_REGEX.matches(this)
