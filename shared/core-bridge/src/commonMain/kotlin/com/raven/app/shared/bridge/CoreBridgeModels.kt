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

data class SiteMediaCardModel(
    val siteId: String,
    val id: String,
    val title: String,
    val url: String,
    val coverUrl: String,
    val kind: String,
    val subtitle: String? = null,
    val durationSeconds: Int? = null,
    val pageCount: Int? = null,
    val tags: List<String> = emptyList(),
)

data class SiteHomeSectionModel(
    val id: String,
    val title: String,
    val items: List<SiteMediaCardModel>,
)

data class SiteHomeFeedModel(
    val sections: List<SiteHomeSectionModel>,
    val hasMore: Boolean,
)

data class SiteFeedPageModel(
    val items: List<SiteMediaCardModel>,
    val page: Int,
    val hasNext: Boolean,
)

data class SiteVideoStreamModel(
    val label: String,
    val url: String,
    val qualityHeight: Int? = null,
    val mimeType: String? = null,
    val isHls: Boolean = false,
    val headersJson: String = "{}",
)

data class SiteSubtitleTrackModel(
    val label: String,
    val language: String,
    val url: String,
    val mimeType: String? = null,
)

data class SiteVideoDetailModel(
    val item: SiteMediaCardModel,
    val description: String,
    val authors: List<String>,
    val streams: List<SiteVideoStreamModel>,
    val subtitles: List<SiteSubtitleTrackModel>,
)

data class SiteGalleryPageRefModel(
    val index: Int,
    val pageUrl: String,
    val thumbnailUrl: String? = null,
)

data class SiteGalleryDetailModel(
    val item: SiteMediaCardModel,
    val description: String,
    val authors: List<String>,
    val pages: List<SiteGalleryPageRefModel>,
    val totalPages: Int,
)

data class SiteGalleryPageInfoModel(
    val index: Int,
    val pageUrl: String,
    val imageUrl: String,
    val originalUrl: String? = null,
    val headersJson: String = "{}",
)
