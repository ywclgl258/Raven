package com.raven.app.core.model

import kotlinx.serialization.Serializable

/**
 * Complete encrypted-backup payload for native Raven format (`RVNBK01`).
 * Never includes session cookies, auth tokens, encryption keys, or media binaries.
 */
@Serializable
data class RavenBackupPayload(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAt: Long,
    val appVersion: String = "",
    val watchProgress: List<WatchProgress> = emptyList(),
    val readingProgress: List<ReadingProgress> = emptyList(),
    val favorites: List<FavoriteItem> = emptyList(),
    val shelves: List<Shelf> = emptyList(),
    val shelfItems: List<ShelfItem> = emptyList(),
    val smartShelves: List<SmartShelf> = emptyList(),
    val pageBookmarks: List<PageBookmark> = emptyList(),
    val timeBookmarks: List<TimeBookmark> = emptyList(),
    val imageFavorites: List<ImageFavorite> = emptyList(),
    val tagSubscriptions: List<TagSubscription> = emptyList(),
    val seriesFollows: List<SeriesFollow> = emptyList(),
    val savedSearches: List<SavedSearch> = emptyList(),
    val updateInbox: List<UpdateInboxItem> = emptyList(),
    val blockedTerms: List<BlockedTerm> = emptyList(),
    val searchHistory: List<SearchHistoryEntry> = emptyList(),
    val playbackPreferences: List<PlaybackPreferences> = emptyList(),
    val readerPreferences: List<ReaderPreferences> = emptyList(),
    val siteLanguages: Map<SiteId, ComicLanguage> = emptyMap(),
    val settings: Map<String, String> = emptyMap(),
    val customTagTranslations: List<TagTranslationEntry> = emptyList(),
    /** Schema v18: novel bookmarks/highlights/notes. Older payloads decode to an empty list. */
    val novelAnnotations: List<NovelAnnotation> = emptyList(),
    /** Schema v18: reading-time sessions. Older payloads decode to an empty list. */
    val readingSessions: List<ReadingSession> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1
        const val NATIVE_MAGIC: String = "RVNBK01"
        const val LEGACY_R34V_MAGIC: String = "R34VBK01"
        const val MAX_PLAINTEXT_BYTES: Int = 16 * 1024 * 1024

        // Canonical collection bounds shared by `BackupValidator` (reject on import/export) and
        // `BackupMerger` (trim the merged union before it is written). A restore that accepts an
        // incoming payload must therefore always produce a payload that exports again — the
        // "restore then immediately export" regression depends on these bounds agreeing.
        const val MAX_SHELVES: Int = 1_000
        const val MAX_ITEMS_PER_SHELF: Int = 50_000
        const val MAX_SMART_SHELVES: Int = 1_000
        const val MAX_PAGE_BOOKMARKS: Int = 50_000
        const val MAX_TIME_BOOKMARKS: Int = 5_000
        const val MAX_IMAGE_FAVORITES: Int = 20_000
        const val MAX_SAVED_SEARCHES: Int = 1_000
        const val MAX_INBOX_ITEMS: Int = 10_000
        const val MAX_CUSTOM_TAG_TRANSLATIONS: Int = 50_000
        const val MAX_SEARCH_HISTORY_PER_SITE: Int = 30
        const val MAX_NOVEL_ANNOTATIONS: Int = 50_000
        const val MAX_READING_SESSIONS: Int = 200_000
        // Per-site caps. Watch/reading progress use the 500-per-site DAO prune, so merging keeps
        // that independent.
        const val MAX_FAVORITES_PER_SITE: Int = 50_000
        const val MAX_SUBSCRIPTIONS_PER_SITE: Int = 5_000
        const val MAX_BLOCKED_PER_SITE: Int = 10_000

        // Editorial bounds: writers (tag editor, legacy adapter) clamp to these so data that is
        // already in the app never trips the backup validator on the next export.
        const val MAX_TAG_CHINESE_NAME_LENGTH: Int = 200
        const val MAX_TAG_SLUG_LENGTH: Int = 200
        const val MAX_TAG_NAMESPACE_LENGTH: Int = 64
        const val MAX_TAG_INTRO_LENGTH: Int = 2_048
    }
}
