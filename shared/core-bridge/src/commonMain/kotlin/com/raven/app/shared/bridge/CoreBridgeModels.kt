package com.raven.app.shared.bridge

import com.raven.app.shared.bridge.port.VideoMediaRequest

class PlaybackModel(val request: VideoMediaRequest, val audioOffer: AudioOfferModel?)

data class CoreHealthSnapshot(
    val coreVersion: String,
    val sqliteVersion: String,
    val dbUserVersion: Int,
    val loadedPluginCount: Int,
    val targetArch: String,
)

data class RollbackChange(
    val table: String,
    val added: ULong,
    val updated: ULong,
    val removed: ULong,
)

/** Counts each changed shared key once. Settings use different schemas and stay separate. */
data class RollbackComparison(
    val table: String,
    val onlyV20: ULong = 0uL,
    val onlyV21: ULong = 0uL,
    val sameResult: ULong = 0uL,
    val differentWrites: ULong = 0uL,
    val deleteVsWrite: ULong = 0uL,
    val differentBaselines: ULong = 0uL,
)

/** Per-table changes against each store's own baseline, without any row contents. */
class RollbackInspection internal constructor(
    val v20: List<RollbackChange>,
    val v21: List<RollbackChange>,
    val shared: List<RollbackComparison>,
    lease: AutoCloseable,
) : AutoCloseable by lease

data class SharedLinkPreview(val siteIds: List<String>, val host: String)

data class PluginSummaryModel(
    val id: String,
    val name: String,
    val primaryKind: String,
    val version: String,
)

enum class SiteAuthMode { UNAVAILABLE, LOAD_PLUGIN, NO_LOGIN, WEB_VIEW, COOKIE_IMPORT, CREDENTIALS, JWT }

data class BrowseSiteModel(val plugin: PluginSummaryModel, val incognito: Boolean)

data class DirectoryScopeModel(val key: String, val label: String)

data class DirectoryTargetModel(
    val siteId: String,
    val title: String,
    val query: String,
    val sectionId: String?,
    val category: String?,
    val scope: String?,
)

data class DirectoryEntryModel(
    val id: String,
    val name: String,
    val count: Long?,
    val target: DirectoryTargetModel?,
)

data class DirectoryPageModel(val entries: List<DirectoryEntryModel>, val nextPage: Int?)

data class BrowseNavigationModel(val sites: List<BrowseSiteModel>, val selected: String?)

data class SearchBatchModel(
    val items: List<SiteMediaCardModel>,
    val pending: List<String>,
    val failed: List<String>,
    val hasMore: Boolean,
)

class CrossSearchSession internal constructor(
    val plan: suspend (Boolean) -> SearchBatchModel,
    val next: suspend (List<String>) -> SearchBatchModel,
    val follow: suspend (String) -> Unit,
    handle: AutoCloseable,
) : AutoCloseable by handle

data class BackgroundSourceModel(val id: String, val siteId: String)
data class BackgroundInboxModel(val follows: List<BackgroundSourceModel>, val unread: Int)

data class FollowedSearchModel(val id: String, val siteId: String, val query: String)

data class InboxEntryModel(
    val id: String,
    val siteId: String,
    val source: String,
    val title: String,
    val read: Boolean,
    val canOpen: Boolean,
)

data class InboxSnapshotModel(val follows: List<FollowedSearchModel>, val entries: List<InboxEntryModel>)

data class BrowseItemRefModel(val id: String, val title: String)

data class BrowseRequestModel(
    val siteId: String,
    val query: String = "",
    val sort: String = "latest",
    val kind: String? = null,
    val tags: List<String> = emptyList(),
    val page: Int = 1,
    val cursor: String? = null,
    val existing: List<BrowseItemRefModel> = emptyList(),
    val knownTags: List<String> = emptyList(),
    val language: String = "zh",
    val sectionId: String? = null,
    val category: String? = null,
    val scope: String? = null,
)

data class BrowseSectionModel(val id: String, val title: String, val indices: List<Int>)

data class BrowsePageModel(
    val sections: List<BrowseSectionModel>,
    val items: List<SiteMediaCardModel>,
    val order: List<Int>,
    val page: Int,
    val nextPage: Int?,
    val nextCursor: String?,
    val availableTags: List<String>,
)

data class DbInvalidationEventModel(
    val tables: List<String>,
    val timestampMs: Long,
) {
    /** An empty table list signals missed commits at either end of the bridge. */
    val requiresFullRefresh: Boolean get() = tables.isEmpty()
}

data class PrivacySettingsModel(
    val globalIncognito: Boolean,
    val siteIncognitoIds: Set<String>,
    val hiddenSiteIds: Set<String>,
    val hiddenShelfIds: Set<String>,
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
    val siteId: String? = null,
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

class AudioOfferModel(
    val id: String,
    val trackCount: Int,
    val enqueue: suspend () -> Unit,
    private val release: () -> Unit,
) : AutoCloseable {
    override fun close() = release()
}

class AudioDownloadJob internal constructor(
    val id: String,
    val siteId: String,
    val delayMs: Long,
    val execute: suspend (ensureLoaded: suspend (String) -> Unit) -> Unit,
)

data class LocalAudioTrack(val label: String, val url: String)

data class SiteVideoDetailModel(
    val item: SiteMediaCardModel,
    val description: String,
    val authors: List<String>,
    val streams: List<SiteVideoStreamModel>,
    val subtitles: List<SiteSubtitleTrackModel>,
    val audioOffer: AudioOfferModel? = null,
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

data class LibraryDownloadModel(
    val id: String,
    val siteId: String,
    val mediaId: String,
    val title: String,
    val kind: String,
    val status: String,
    val progress: Float,
    val pinnedKeep: Boolean,
    val storageLocation: String,
    val sizeBytes: Long,
    val localPath: String?,
)

enum class WorkRoute { LIVE_READER, LIVE_PLAYER, LOCAL_READER, LOCAL_PLAYER, SAVED_INFO }

class LocalBookModel internal constructor(
    val pageCount: Int,
    val cacheId: ULong,
    val readPage: (Int) -> ByteArray,
    private val release: () -> Unit,
) : AutoCloseable {
    override fun close() = release()
}

data class ReaderChapterModel(val id: String, val title: String)

class NovelOfferModel(
    val id: String,
    val chapterCount: Int,
    val enqueue: suspend () -> Unit,
)

class ReaderContentModel internal constructor(
    val title: String,
    val chapter: ReaderChapterModel?,
    val chapters: List<ReaderChapterModel>,
    val paragraphs: List<String>,
    val novelOffer: NovelOfferModel?,
    val pageUrls: List<String>,
    val totalPages: Int,
    val resumeIndex: Int,
    val saveProgress: (Int) -> Boolean,
    val readImage: suspend (String, Boolean, Boolean) -> ByteArray,
    val chapterBook: LocalBookModel? = null,
)

data class OpenedWorkModel(
    val siteId: String,
    val mediaId: String,
    val title: String,
    val kind: String,
    val route: WorkRoute,
    val url: String,
    val book: LocalBookModel?,
    val audioTracks: List<LocalAudioTrack> = emptyList(),
) : AutoCloseable {
    override fun close() {
        book?.close()
    }
}
