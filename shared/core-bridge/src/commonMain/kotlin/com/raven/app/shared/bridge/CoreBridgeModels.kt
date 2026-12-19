package com.raven.app.shared.bridge

data class CoreHealthSnapshot(
    val coreVersion: String,
    val sqliteVersion: String,
    val dbUserVersion: Int,
    val loadedPluginCount: Int,
    val targetArch: String,
)

data class PluginSummaryModel(
    val id: String,
    val name: String,
    val primaryKind: String,
    val version: String,
)

data class DbInvalidationEventModel(
    val tables: List<String>,
    val timestampMs: Long,
)

data class FavoriteRecordModel(
    val siteId: String,
    val kind: String,
    val targetId: String,
    val title: String,
    val url: String,
    val coverUrl: String = "",
    val addedAt: Long,
    val extra: String = "{}",
)

data class LibrarySearchHitModel(
    val rowId: Long,
    val source: String,
    val siteId: String,
    val targetId: String,
    val mediaId: String,
    val kind: String,
    val title: String,
    val subtitle: String,
    val url: String,
    val pageNumber: Long,
    val positionMs: Long,
)

data class ImageValidationModel(
    val format: String,
    val mimeType: String,
    val defaultExtension: String,
)

data class CbzInspectModel(
    val pageCount: Int,
    val totalBytes: Long,
    val bookSha256: String,
)

data class ProxyStatusModel(
    val running: Boolean,
    val port: Int,
)

data class ProxyStreamRequest(
    val streamId: String,
    val targetUrl: String,
    val headersJson: String = "{}",
    val contentType: String? = null,
    val incognito: Boolean = false,
    val streamCacheEnabled: Boolean = false,
    val seekCacheEnabled: Boolean = true,
    val allowUpstream: Boolean = true,
)

data class MigrationSummaryModel(
    val copiedFiles: Long,
    val skippedFiles: Long,
    val totalBytes: Long,
    val verifiedSha256: Boolean,
    val galleryDirsCompleted: Long,
)
