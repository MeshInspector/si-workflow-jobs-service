package io.smileinspector.workflowjobs.mapper

import io.smileinspector.workflowjobs.client.dto.CaseFileUrlDto
import io.smileinspector.workflowjobs.dto.JobResponseDto
import io.smileinspector.workflowjobs.dto.UploadFileDto
import io.smileinspector.workflowjobs.entity.JobFile

fun List<CaseFileUrlDto>.toUploadFiles(folder: String) = map {
    UploadFileDto(id = it.uid, name = it.filePath.removePrefix(folder), uploadUrl = it.url)
}

fun List<JobFile>.toInput(downloadUrls: Map<String, String>) = map {
    JobResponseDto.InputDto(
        id = it.uid,
        name = it.path,
        referenceId = it.referenceId,
        downloadUrl = downloadUrls[it.path]
    )
}

fun List<JobFile>.toOutput(downloadUrls: Map<String, String>) = map {
    JobResponseDto.OutputDto(id = it.uid, name = it.path, downloadUrl = downloadUrls[it.path])
}
