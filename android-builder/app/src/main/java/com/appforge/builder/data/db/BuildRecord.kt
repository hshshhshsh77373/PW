package com.appforge.builder.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class BuildStatus { PENDING, APPLYING, BUILDING, SUCCESS, FAILURE, CANCELLED }

@Entity(tableName = "build_records")
data class BuildRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val homeUrl: String = "",
    val domain: String = "",
    val appName: String = "",
    val appId: String = "",
    val repo: String = "",
    val branch: String = "",
    val commitSha: String? = null,
    val runId: Long? = null,
    val runUrl: String? = null,
    val runNumber: Int? = null,
    val status: BuildStatus = BuildStatus.PENDING,
    val apkUrl: String? = null,
    val apkName: String? = null,
    val releaseUrl: String? = null,
    val releaseTag: String? = null,
    val elapsedMs: Long = 0L,
    val lastLogs: String? = null,
    val errorMessage: String? = null
)
