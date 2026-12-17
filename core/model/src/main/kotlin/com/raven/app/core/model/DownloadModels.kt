package com.raven.app.core.model

import kotlinx.serialization.Serializable

@Serializable
data class DownloadItem(
    val id: String,
    val siteId: SiteId,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String = "",
    val kind: DownloadKind,
    val status: DownloadStatus,
    val quality: String? = null,
    val groupName: String = "",
    val progressFraction: Float = 0f,
    val completedUnits: Int = 0,
    val totalUnits: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long? = null,
    val selectedPages: List<Int> = emptyList(),
    val errorCategory: DownloadErrorCategory? = null,
    val errorMessage: String? = null,
    val retryAtEpochMs: Long? = null,
    val priority: Int = 0,
    val storageLocation: StorageLocation = StorageLocation.PRIVATE,
    val localPath: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = createdAt,
    val pinnedKeep: Boolean = false,
    /** Null for legacy video rows and downloads without a video source. */
    val isSiteDownload: Boolean? = null,
    /** Snapshot of the work's tags captured when the download was enqueued. */
    val tags: List<TagRef> = emptyList(),
)
