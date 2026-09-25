package com.appforge.builder.github

data class FileContent(
    val path: String,
    val sha: String,
    val content: String,
    val encoding: String = "base64"
)

data class BranchInfo(
    val name: String,
    val commitSha: String,
    val treeSha: String
)

data class RepositoryBranch(
    val name: String,
    val commitSha: String
)

data class TreeEntry(
    val path: String,
    val mode: String = "100644",
    val type: String = "blob",
    val sha: String
)

data class WorkflowRun(
    val id: Long,
    val name: String,
    val status: String,       // queued, in_progress, completed
    val conclusion: String?,  // success, failure, cancelled, skipped, neutral
    val htmlUrl: String,
    val createdAt: String,
    val updatedAt: String,
    val runNumber: Int,
    val headBranch: String,
    val headSha: String
)

data class WorkflowJob(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String?,
    val startedAt: String?,
    val completedAt: String?,
    val steps: List<WorkflowStep>,
    val htmlUrl: String = ""
)

data class WorkflowStep(
    val name: String,
    val status: String,
    val conclusion: String?,
    val number: Int,
    val startedAt: String?,    // ISO-8601 from GitHub API
    val completedAt: String?   // ISO-8601, null if still running
)

data class Release(
    val id: Long,
    val tagName: String,
    val name: String,
    val htmlUrl: String,
    val assets: List<ReleaseAsset>
)

data class ReleaseAsset(
    val name: String,
    val browserDownloadUrl: String,
    val size: Long,
    val apiUrl: String = ""   // api.github.com asset URL — used for auth-aware redirect resolution
)
