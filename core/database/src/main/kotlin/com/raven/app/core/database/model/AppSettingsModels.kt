package com.raven.app.core.database.model

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.ThemeMode
import kotlinx.serialization.Serializable

/**
 * Complete reactive snapshot of Preferences DataStore (`raven_settings.preferences_pb`).
 */
@Serializable
data class AppSettings(
    val activeSiteId: SiteId = DEFAULT_ACTIVE_SITE_ID,
    /** `null` keeps the last active site; a value is applied once on process cold start. */
    val startupDefaultSiteId: SiteId? = null,
    /**
     * Order of pinned sites. When [dynamicSiteSorting] is off this is also the displayed order.
     */
    val pinnedSiteIds: List<SiteId> = emptyList(),
    /**
     * `true` keeps the usage-frequency ordering (pinned + category groups sorted by visit count).
     * `false` keeps [pinnedSiteIds] in manual order and category groups in registry order.
     */
    val dynamicSiteSorting: Boolean = DEFAULT_DYNAMIC_SITE_SORTING,
    val crossSearchSiteIds: List<SiteId> = emptyList(),
    val siteOpenCounts: Map<SiteId, Int> = emptyMap(),
    val sectionOpenCounts: Map<SiteId, Map<String, Int>> = emptyMap(),
    val siteLanguages: Map<SiteId, ComicLanguage> = emptyMap(),
    val siteExploreFilters: Map<SiteId, ExploreFilterState> = emptyMap(),
    val translateTags: Boolean = true,
    val autoFullscreen: Boolean = false,
    val preferredQuality: String = DEFAULT_PREFERRED_QUALITY,
    val defaultPlaybackSpeed: Float = DEFAULT_PLAYBACK_SPEED,
    val streamCacheEnabled: Boolean = false,
    val seekCacheEnabled: Boolean = true,
    val downloadUnmeteredOnly: Boolean = false,
    val seriesAutoCacheCount: Int = 2,
    val offlineCleanup: OfflineAutoCleanupPolicy = OfflineAutoCleanupPolicy.OFF,
    val downloadView: DownloadViewPreferences = DownloadViewPreferences(),
    val favoritesGroupMode: String = "NONE",
    val storageLocation: StorageLocation = StorageLocation.PRIVATE,
    val pendingStorageLocation: StorageLocation? = null,
    val reduceTransparency: Boolean = false,
    val uiSoundEffectsEnabled: Boolean = true,
    val reduceMotion: Boolean = false,
    val hapticFeedbackEnabled: Boolean = true,
    val railExtended: Boolean = false,
    val autoUpdateCheck: Boolean = true,
    val siteSwitchTutorialSeen: Boolean = false,
    val seenTutorials: Set<String> = com.raven.app.core.model.FeatureTutorialIds.ALL,
    val tagDictAutoSync: Boolean = true,
    val tagDictEtag: String = "",
    val tagDictReleaseTag: String = "",
    val tagDictUpdatedAt: Long = 0L,
    val blockTagsGlobally: Boolean = true,
    val blockedTermsEnabled: Boolean = true,
    // Phase B / C playback, reader & background sync settings
    val autoplayVideo: Boolean = true,
    /** Automatically advances sequential playback queues after a short foreground countdown. */
    val autoContinueQueue: Boolean = false,
    val backgroundAudioPlayback: Boolean = false,
    /** Auto-enter picture-in-picture when leaving the player while playing (API 31+). */
    val autoPipEnabled: Boolean = true,
    val readerTapZonesEnabled: Boolean = true,
    val readerShowStatusBar: Boolean = false,
    val readerPrefetchPages: Int = DEFAULT_READER_PREFETCH_PAGES,
    val readerMemoryBudgetMb: Int = DEFAULT_READER_MEMORY_BUDGET_MB,
    val readerAutoSplitWidePages: Boolean = false,
    val readerImageUpscaleScale: Int = 1,
    val novelTypography: NovelTypographySettings = NovelTypographySettings(),
    val imageLoadConcurrency: Int = DEFAULT_IMAGE_CONCURRENCY,
    val backgroundSubscriptionSync: Boolean = true,
    // Phase D privacy, app lock, incognito & WebDAV sync metadata
    val privacyScreenSecure: Boolean = false,
    val appLockEnabled: Boolean = false,
    val appLockTimeoutSeconds: Int = 0,
    val incognitoMode: Boolean = false,
    val incognitoSiteIds: Set<String> = emptySet(),
    val webDavLastSyncAt: Long = 0L,
    val updateNotificationsEnabled: Boolean = false,
    val webDavAutoSync: WebDavAutoSyncState = WebDavAutoSyncState(),
    val hiddenSiteIds: Set<SiteId> = emptySet(),
    // Phase 3 / 4 persisted player subtitle, audio, resize & retention settings
    val subtitleFontScale: Float = DEFAULT_SUBTITLE_FONT_SCALE,
    val subtitleBottomMarginFraction: Float = DEFAULT_SUBTITLE_BOTTOM_MARGIN_FRACTION,
    val subtitleStrokeAlpha: Float = DEFAULT_SUBTITLE_STROKE_ALPHA,
    val defaultResizeMode: String = DEFAULT_RESIZE_MODE,
    val volumeBoostPercent: Int = DEFAULT_VOLUME_BOOST_PERCENT,
    val seriesRetentionMaxChapters: Int = 0,
    val autoDeleteReadChapters: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicColorEnabled: Boolean = false,
    /** True when the device-local lock preference contains an explicit false. */
    val appLockExplicitlyDisabled: Boolean = false,
    /** Default font family for novel reader (global). `SANS` / `SERIF` / `MONO` / `SYSTEM`. */
    val novelFontFamily: String = DEFAULT_NOVEL_FONT_FAMILY,
    /** Default page animation for novel reader (global). `SLIDE` / `FADE` / `NONE`. */
    val novelPageAnimation: String = DEFAULT_NOVEL_PAGE_ANIMATION,
    /** Audio equalizer enabled. */
    val audioEqualizerEnabled: Boolean = false,
    /** Audio equalizer bands in millibels as JSON array. Default empty = flat. */
    val audioEqualizerBands: String = "[]",
    /** Audio playback speed. */
    val audioPlaybackSpeed: Float = 1.0f,
    /** Audio seek step seconds. */
    val audioSeekStepSeconds: Int = 15,
) {
    fun isIncognitoForSite(siteId: String?): Boolean =
        incognitoMode || (siteId != null && siteId in incognitoSiteIds)

    fun isIncognitoForSite(siteId: SiteId?): Boolean =
        isIncognitoForSite(siteId?.value)

    fun languageFor(siteId: SiteId): ComicLanguage = siteLanguages[siteId] ?: ComicLanguage.ALL

    fun exploreFilterFor(siteId: SiteId): ExploreFilterState =
        siteExploreFilters[siteId] ?: ExploreFilterState()

    fun siteOpenCount(siteId: SiteId): Int = siteOpenCounts[siteId] ?: 0

    fun hasSeenTutorial(tutorialId: String): Boolean = tutorialId in seenTutorials

    fun sectionOpenCount(siteId: SiteId, sectionId: String): Int =
        sectionOpenCounts[siteId]?.get(sectionId) ?: 0

    fun <T> sortSitesByUsage(sites: List<T>, siteIdSelector: (T) -> SiteId): List<T> {
        if (!dynamicSiteSorting || siteOpenCounts.isEmpty() || sites.size <= 1) return sites
        return sites.sortedByDescending { siteOpenCount(siteIdSelector(it)) }
    }

    fun <T> sortSectionsByUsage(
        siteId: SiteId,
        sections: List<T>,
        sectionIdSelector: (T) -> String,
    ): List<T> {
        val counts = sectionOpenCounts[siteId]
        if (counts.isNullOrEmpty() || sections.size <= 1) return sections
        return sections.sortedByDescending { counts[sectionIdSelector(it)] ?: 0 }
    }

    fun sortMediaKindsByUsage(
        sites: List<SiteDescriptor>,
        defaultOrder: List<MediaKind> = DEFAULT_MEDIA_KIND_ORDER,
    ): List<MediaKind> {
        if (siteOpenCounts.isEmpty()) return defaultOrder
        val groupTotals = LinkedHashMap<MediaKind, Long>(defaultOrder.size)
        for (site in sites) {
            val count = siteOpenCount(site.id)
            if (count > 0) {
                groupTotals[site.primaryKind] = (groupTotals[site.primaryKind] ?: 0L) + count
            }
        }
        if (groupTotals.isEmpty()) return defaultOrder
        return defaultOrder.sortedByDescending { groupTotals[it] ?: 0L }
    }

    companion object {
        val DEFAULT_ACTIVE_SITE_ID: SiteId = SiteId.HANIME1
        val DEFAULT_MEDIA_KIND_ORDER: List<MediaKind> =
            listOf(MediaKind.VIDEO, MediaKind.COMIC, MediaKind.SERIAL_COMIC, MediaKind.PHOTO, MediaKind.AUDIO, MediaKind.NOVEL)
        const val DEFAULT_PREFERRED_QUALITY: String = "auto"
        const val DEFAULT_DYNAMIC_SITE_SORTING: Boolean = true
        const val DEFAULT_PLAYBACK_SPEED: Float = 1.0f
        const val MIN_PLAYBACK_SPEED: Float = 0.25f
        const val MAX_PLAYBACK_SPEED: Float = 3.0f
        const val DEFAULT_READER_PREFETCH_PAGES: Int = 3
        const val MIN_READER_PREFETCH_PAGES: Int = 1
        const val MAX_READER_PREFETCH_PAGES: Int = 6
        const val DEFAULT_READER_MEMORY_BUDGET_MB: Int = 24
        const val MIN_READER_MEMORY_BUDGET_MB: Int = 16
        const val MAX_READER_MEMORY_BUDGET_MB: Int = 96
        const val DEFAULT_IMAGE_CONCURRENCY: Int = 3
        const val MIN_IMAGE_CONCURRENCY: Int = 2
        const val MAX_IMAGE_CONCURRENCY: Int = 3
        const val DEFAULT_SUBTITLE_FONT_SCALE: Float = 1.0f
        const val MIN_SUBTITLE_FONT_SCALE: Float = 0.5f
        const val MAX_SUBTITLE_FONT_SCALE: Float = 2.0f
        const val DEFAULT_SUBTITLE_BOTTOM_MARGIN_FRACTION: Float = 0.08f
        const val MIN_SUBTITLE_BOTTOM_MARGIN_FRACTION: Float = 0.0f
        const val MAX_SUBTITLE_BOTTOM_MARGIN_FRACTION: Float = 0.30f
        const val DEFAULT_SUBTITLE_STROKE_ALPHA: Float = 0.75f
        const val MIN_SUBTITLE_STROKE_ALPHA: Float = 0.0f
        const val MAX_SUBTITLE_STROKE_ALPHA: Float = 1.0f
        const val DEFAULT_RESIZE_MODE: String = "FIT"
        const val DEFAULT_VOLUME_BOOST_PERCENT: Int = 100
        const val MIN_VOLUME_BOOST_PERCENT: Int = 100
        const val MAX_VOLUME_BOOST_PERCENT: Int = 200
        const val DEFAULT_NOVEL_FONT_FAMILY: String = "SANS"
        const val DEFAULT_NOVEL_PAGE_ANIMATION: String = "SLIDE"
        const val MIN_AUDIO_PLAYBACK_SPEED: Float = 0.25f
        const val MAX_AUDIO_PLAYBACK_SPEED: Float = 3.0f
        const val MIN_AUDIO_SEEK_STEP_SECONDS: Int = 1
        const val MAX_AUDIO_SEEK_STEP_SECONDS: Int = 120
    }
}
