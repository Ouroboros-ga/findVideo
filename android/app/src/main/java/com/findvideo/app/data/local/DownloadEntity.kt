package com.findvideo.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

object DownloadStatus {
    const val QUEUED = "queued"
    const val RUNNING = "running"
    const val COMPLETED = "completed"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"
}

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val url: String,
    val platform: String,
    val mediaType: String,
    val mimeType: String,
    val filename: String,
    val localPath: String = "",
    val mediaStoreUri: String? = null,
    val thumbnailUrl: String? = null,
    val status: String = DownloadStatus.QUEUED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val errorMessage: String? = null,
    val isUnread: Boolean = true,
    val referer: String? = null,
    val audioUrl: String? = null,
    val sourceKey: String? = null,
    val useBackendCookie: Boolean = false,
    val useWebViewCookie: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)
