package com.raven.app.core.security

import com.raven.app.core.common.PortableSiteIds
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.sitespi.SiteRegistry

/**
 * Validates [RavenBackupPayload] against schema version, collection bounds, strict HTTPS
 * host ownership (via [SiteRegistry] + retired hosts), local URI format (`ravenlocal://` and
 * legacy `r34local://`), and strict exclusion of credentials/secrets in settings.
 *
 * The per-collection rules live in `BackupValidatorCollections`, `BackupValidatorLibrary` and
 * `BackupValidatorSettings` as [BackupValidationContext] extensions.
 */
class BackupValidator(
    private val siteRegistryProvider: () -> SiteRegistry,
) {
    constructor(siteRegistry: SiteRegistry) : this({ siteRegistry })

    fun validate(
        payload: RavenBackupPayload,
        registryOverride: SiteRegistry? = null,
    ): BackupSummary = validatePages(
        metadata = payload,
        registry = registryOverride ?: siteRegistryProvider(),
        pages = { sequenceOf(payload) },
    )

    /** Consume each list once in wire order so WebDAV can fingerprint the same pages during validation. */
    internal fun validatePages(
        metadata: RavenBackupPayload,
        registry: SiteRegistry,
        pages: (String) -> Sequence<RavenBackupPayload>,
        onPage: (String, RavenBackupPayload) -> Unit = { _, _ -> },
    ): BackupSummary = with(BackupValidationContext(registry, pages, onPage)) {
        checkRule(metadata.schemaVersion == RavenBackupPayload.CURRENT_SCHEMA_VERSION) {
            "不支持的备份版本：${metadata.schemaVersion}"
        }
        checkRule(metadata.exportedAt >= 0L) { "备份导出时间戳无效" }
        checkRule(metadata.appVersion.length <= 128) { "应用版本字段过长" }

        val watchProgressCount = validateWatchProgress()
        val readingProgressCount = validateReadingProgress()
        val favoritesCount = validateFavorites()
        val (shelvesCount, shelfItemsCount) = validateShelves()
        val smartShelvesCount = validateSmartShelves()
        val pageBookmarksCount = validatePageBookmarks()
        val timeBookmarksCount = validateTimeBookmarks()
        val imageFavoritesCount = validateImageFavorites()
        val tagSubscriptionsCount = validateSubscriptions()
        val seriesFollowsCount = validateSeriesFollows()
        val savedSearchesCount = validateSavedSearches()
        val updateInboxCount = validateUpdateInbox()
        val blockedTermsCount = validateBlockedTerms()
        val searchHistoryCount = validateSearchHistory()
        validatePlaybackPreferences()
        validateReaderPreferences()
        metadata.siteLanguages.keys.forEach(::validateSite)
        validateSettings(metadata.settings)
        val customTagTranslationsCount = validateCustomTags()
        validateNovelAnnotations()
        validateReadingSessions()

        BackupSummary(
            schemaVersion = metadata.schemaVersion,
            exportedAt = metadata.exportedAt,
            appVersion = metadata.appVersion,
            watchProgressCount = watchProgressCount,
            readingProgressCount = readingProgressCount,
            favoritesCount = favoritesCount,
            shelvesCount = shelvesCount,
            shelfItemsCount = shelfItemsCount,
            smartShelvesCount = smartShelvesCount,
            pageBookmarksCount = pageBookmarksCount,
            timeBookmarksCount = timeBookmarksCount,
            imageFavoritesCount = imageFavoritesCount,
            tagSubscriptionsCount = tagSubscriptionsCount,
            seriesFollowsCount = seriesFollowsCount,
            savedSearchesCount = savedSearchesCount,
            updateInboxCount = updateInboxCount,
            blockedTermsCount = blockedTermsCount,
            searchHistoryCount = searchHistoryCount,
            siteIdsPresent = sitesPresent.toSet(),
            retiredSiteIdsPresent = sitesPresent.filterTo(LinkedHashSet(), registry::isRetired),
            customTagTranslationsCount = customTagTranslationsCount,
        )
    }

    companion object {
        const val MAX_URL_LENGTH: Int = 16_384
        const val MAX_ID_LENGTH: Int = 2_048
        const val MAX_TEXT_LENGTH: Int = 4_096
        const val MAX_NAME_LENGTH: Int = 80
        const val MAX_NOTE_LENGTH: Int = 1_000
        const val MAX_PAGE_INDEX: Int = 100_000
        const val MAX_SCROLL_OFFSET: Int = 10_000_000

        const val MAX_HISTORY_PER_SITE: Int = 500
        const val MAX_FAVORITES_PER_SITE: Int = 50_000
        // Canonical bounds live in `RavenBackupPayload` so the merger and the validator cannot drift.
        const val MAX_SHELVES: Int = RavenBackupPayload.MAX_SHELVES
        const val MAX_ITEMS_PER_SHELF: Int = RavenBackupPayload.MAX_ITEMS_PER_SHELF
        const val MAX_SMART_SHELVES: Int = RavenBackupPayload.MAX_SMART_SHELVES
        const val MAX_SMART_SHELF_TAGS: Int = 32
        const val MAX_SMART_SHELF_SITES: Int = 64
        const val MAX_PAGE_BOOKMARKS: Int = RavenBackupPayload.MAX_PAGE_BOOKMARKS
        const val MAX_TIME_BOOKMARKS: Int = RavenBackupPayload.MAX_TIME_BOOKMARKS
        const val MAX_IMAGE_FAVORITES: Int = RavenBackupPayload.MAX_IMAGE_FAVORITES
        const val MAX_SUBSCRIPTIONS_PER_SITE: Int = 5_000
        const val MAX_SAVED_SEARCHES: Int = RavenBackupPayload.MAX_SAVED_SEARCHES
        const val MAX_INBOX_ITEMS: Int = RavenBackupPayload.MAX_INBOX_ITEMS
        const val MAX_BLOCKED_PER_SITE: Int = 10_000
        const val MAX_SEARCH_HISTORY_PER_SITE: Int = RavenBackupPayload.MAX_SEARCH_HISTORY_PER_SITE
        const val MAX_CUSTOM_TAG_TRANSLATIONS: Int = RavenBackupPayload.MAX_CUSTOM_TAG_TRANSLATIONS
        const val MAX_NOVEL_ANNOTATIONS: Int = RavenBackupPayload.MAX_NOVEL_ANNOTATIONS
        const val MAX_READING_SESSIONS: Int = RavenBackupPayload.MAX_READING_SESSIONS
        const val MAX_NAMESPACE_LENGTH: Int = RavenBackupPayload.MAX_TAG_NAMESPACE_LENGTH
        const val MAX_TAG_LENGTH: Int = RavenBackupPayload.MAX_TAG_CHINESE_NAME_LENGTH

        val LOCAL_SHA256_REGEX: Regex = Regex("^[a-f0-9]{64}$")
        val LOCAL_ITEM_URI_REGEX: Regex = Regex("^(ravenlocal|r34local)://[a-f0-9]{64}$")
        val LOCAL_PAGE_OR_ITEM_URI_REGEX: Regex = Regex("^(ravenlocal|r34local)://[a-f0-9]{64}(/[1-9][0-9]*)?$")

        val BOOLEAN_SETTINGS_KEYS: Set<String> = setOf(
            "translate_tags",
            "auto_fullscreen",
            "auto_download",
            "auto_update_check",
            "auto_update",
            "download_unmetered_only",
            "download_unmetered",
            "dynamic_color_enabled", "reduce_transparency", "reduce_motion",
            "haptic_feedback", "rail_extended", "ui_sound_effects_enabled",
            "stream_cache_enabled",
            "stream_cache",
            "seek_cache_enabled",
            "seek_cache",
            "tag_dict_auto_sync",
            "block_tags_globally",
            "blocked_terms_enabled",
            // Pinned-site display order toggle; exported by exportPortableSettings and re-applied
            // by applyPortableEntries, so the validator must accept it or backups fail to export.
            "dynamic_site_sorting",
            "autoplay_video",
            "auto_continue_queue",
            "background_audio_playback",
            "reader_tap_zones_enabled",
            "reader_show_status_bar",
            "reader_auto_split_wide_pages",
            "background_subscription_sync",
            "auto_delete_read_chapters",
            // v18 audio equalizer toggle.
            "audio_equalizer_enabled",
        )

        val STRING_SETTINGS_KEYS: Set<String> = PortableSiteIds.keys + setOf(
            "active_site_id",
            "startup_default_site_id",
            "preferred_quality",
            "quality",
            "default_playback_speed",
            "native_speed",
            "download_view",
            "theme_mode",
            "reader_prefetch_pages", "reader_image_upscale_scale", "novel_typography",
            "offline_cleanup_days",
            "series_auto_cache_count",
            "subtitle_font_scale",
            "subtitle_bottom_margin_fraction",
            "subtitle_stroke_alpha",
            "default_resize_mode",
            "volume_boost_percent",
            "series_retention_max_chapters",
            // v18. Numeric values are still carried as strings; see `validateSettings`.
            "audio_playback_speed", "audio_seek_step_seconds", "audio_equalizer_bands",
            "novel_font_family", "novel_page_animation",
        )

        val ALLOWED_SETTINGS_KEYS: Set<String> = BOOLEAN_SETTINGS_KEYS + STRING_SETTINGS_KEYS
    }
}
