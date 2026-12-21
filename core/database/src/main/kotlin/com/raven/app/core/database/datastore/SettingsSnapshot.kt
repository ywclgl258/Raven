package com.raven.app.core.database.datastore

import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.datastore.SettingsSerialization.decodeDownloadView
import com.raven.app.core.database.datastore.SettingsSerialization.decodeExploreFilter
import com.raven.app.core.database.datastore.SettingsSerialization.decodeNovelTypography
import com.raven.app.core.database.datastore.SettingsSerialization.decodeSiteId
import com.raven.app.core.database.datastore.SettingsSerialization.decodeSiteIdList
import com.raven.app.core.database.datastore.SettingsSerialization.decodeThemeMode
import com.raven.app.core.database.datastore.SettingsSerialization.decodeWebDavAutoSyncState
import com.raven.app.core.database.datastore.SettingsSerialization.parseStorageLocationOrNull
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.ThemeMode
import java.util.Locale

internal fun mapSettingsSnapshot(prefs: Preferences, installState: RavenInstallState): AppSettings {
    val languages = linkedMapOf<SiteId, ComicLanguage>()
    val exploreFilters = linkedMapOf<SiteId, ExploreFilterState>()
    for ((key, value) in prefs.asMap()) {
        val raw = value as? String ?: continue
        val name = key.name
        when {
            name.startsWith(Keys.SITE_LANGUAGE_PREFIX) -> {
                val siteId = decodeSiteId(name.removePrefix(Keys.SITE_LANGUAGE_PREFIX)) ?: continue
                val language = ComicLanguage.entries.firstOrNull { it.name == raw && it != ComicLanguage.ALL }
                if (language != null) languages[siteId] = language
            }
            name.startsWith(Keys.SITE_EXPLORE_FILTER_PREFIX) -> {
                val siteId = decodeSiteId(name.removePrefix(Keys.SITE_EXPLORE_FILTER_PREFIX)) ?: continue
                decodeExploreFilter(raw)?.let { exploreFilters[siteId] = it }
            }
        }
    }

    val siteCounts = prefs[Keys.SITE_OPEN_COUNTS]
    val sectionCounts = prefs[Keys.SECTION_OPEN_COUNTS]
    val openCounts = nativeOpenCounts(siteCounts, sectionCounts)
    return AppSettings(
        activeSiteId = decodeSiteId(prefs[Keys.ACTIVE_SITE_ID]) ?: AppSettings.DEFAULT_ACTIVE_SITE_ID,
        startupDefaultSiteId = decodeSiteId(prefs[Keys.STARTUP_DEFAULT_SITE_ID]),
        pinnedSiteIds = decodeSiteIdList(prefs[Keys.PINNED_SITE_IDS]).distinct(),
        dynamicSiteSorting = prefs.getOrDefault(Keys.DYNAMIC_SITE_SORTING, AppSettings.DEFAULT_DYNAMIC_SITE_SORTING),
        crossSearchSiteIds = decodeSiteIdList(prefs[Keys.CROSS_SEARCH_SITE_IDS]).distinct(),
        siteOpenCounts = openCounts?.sites ?: decodeSiteOpenCounts(siteCounts),
        sectionOpenCounts = openCounts?.sections ?: decodeSectionOpenCounts(sectionCounts),
        siteLanguages = languages,
        siteExploreFilters = exploreFilters,
        translateTags = prefs.getOrDefault(Keys.TRANSLATE_TAGS, true),
        autoFullscreen = prefs.getOrDefault(Keys.AUTO_FULLSCREEN, false),
        preferredQuality = prefs[Keys.PREFERRED_QUALITY]?.trim()?.takeIf(String::isNotEmpty)
            ?: AppSettings.DEFAULT_PREFERRED_QUALITY,
        defaultPlaybackSpeed = prefs.getOrDefault(Keys.DEFAULT_PLAYBACK_SPEED, AppSettings.DEFAULT_PLAYBACK_SPEED)
            .coerceIn(AppSettings.MIN_PLAYBACK_SPEED, AppSettings.MAX_PLAYBACK_SPEED),
        streamCacheEnabled = prefs.getOrDefault(Keys.STREAM_CACHE_ENABLED, false),
        seekCacheEnabled = prefs.getOrDefault(Keys.SEEK_CACHE_ENABLED, true),
        downloadUnmeteredOnly = prefs.getOrDefault(Keys.DOWNLOAD_UNMETERED_ONLY, false),
        seriesAutoCacheCount = prefs.getOrDefault(Keys.SERIES_AUTO_CACHE_COUNT, 2).coerceIn(1, 5),
        offlineCleanup = OfflineAutoCleanupPolicy.fromDays(prefs[Keys.OFFLINE_CLEANUP_DAYS]),
        downloadView = decodeDownloadView(prefs[Keys.DOWNLOAD_VIEW]),
        favoritesGroupMode = prefs[Keys.FAVORITES_GROUP_MODE] ?: "NONE",
        storageLocation = parseStorageLocationOrNull(prefs[Keys.STORAGE_LOCATION]) ?: StorageLocation.PRIVATE,
        pendingStorageLocation = parseStorageLocationOrNull(prefs[Keys.PENDING_STORAGE_LOCATION]),
        themeMode = decodeThemeMode(prefs[Keys.THEME_MODE]) ?: ThemeMode.DARK,
        dynamicColorEnabled = prefs.getOrDefault(Keys.DYNAMIC_COLOR_ENABLED, false),
        reduceTransparency = prefs.getOrDefault(Keys.REDUCE_TRANSPARENCY, false),
        uiSoundEffectsEnabled = prefs.getOrDefault(Keys.UI_SOUND_EFFECTS_ENABLED, true),
        reduceMotion = prefs.getOrDefault(Keys.REDUCE_MOTION, false),
        hapticFeedbackEnabled = prefs.getOrDefault(Keys.HAPTIC_FEEDBACK, true),
        railExtended = prefs.getOrDefault(Keys.RAIL_EXTENDED, false),
        autoUpdateCheck = prefs.getOrDefault(Keys.AUTO_UPDATE_CHECK, true),
        siteSwitchTutorialSeen = prefs.getOrDefault(Keys.SITE_SWITCH_TUTORIAL_SEEN, false),
        seenTutorials = resolveSeenTutorials(prefs, installState),
        tagDictAutoSync = prefs.getOrDefault(Keys.TAG_DICT_AUTO_SYNC, true),
        tagDictEtag = prefs[Keys.TAG_DICT_ETAG].orEmpty(),
        tagDictReleaseTag = prefs[Keys.TAG_DICT_RELEASE_TAG].orEmpty(),
        tagDictUpdatedAt = prefs.getOrDefault(Keys.TAG_DICT_UPDATED_AT, 0L),
        blockTagsGlobally = prefs.getOrDefault(Keys.BLOCK_TAGS_GLOBALLY, true),
        blockedTermsEnabled = prefs.getOrDefault(Keys.BLOCKED_TERMS_ENABLED, true),
        autoplayVideo = prefs.getOrDefault(Keys.AUTOPLAY_VIDEO, true),
        autoContinueQueue = prefs.getOrDefault(Keys.AUTO_CONTINUE_QUEUE, false),
        backgroundAudioPlayback = prefs.getOrDefault(Keys.BACKGROUND_AUDIO_PLAYBACK, false),
        autoPipEnabled = prefs.getOrDefault(Keys.AUTO_PIP_ENABLED, true),
        readerTapZonesEnabled = prefs.getOrDefault(Keys.READER_TAP_ZONES_ENABLED, true),
        readerShowStatusBar = prefs.getOrDefault(Keys.READER_SHOW_STATUS_BAR, false),
        readerPrefetchPages = prefs.getOrDefault(Keys.READER_PREFETCH_PAGES, AppSettings.DEFAULT_READER_PREFETCH_PAGES)
            .coerceIn(AppSettings.MIN_READER_PREFETCH_PAGES, AppSettings.MAX_READER_PREFETCH_PAGES),
        readerMemoryBudgetMb = prefs.getOrDefault(Keys.READER_MEMORY_BUDGET_MB, AppSettings.DEFAULT_READER_MEMORY_BUDGET_MB)
            .coerceIn(AppSettings.MIN_READER_MEMORY_BUDGET_MB, AppSettings.MAX_READER_MEMORY_BUDGET_MB),
        readerAutoSplitWidePages = prefs.getOrDefault(Keys.READER_AUTO_SPLIT_WIDE_PAGES, false),
        readerImageUpscaleScale = ImageUpscaleMode.fromFactor(prefs.getOrDefault(Keys.READER_IMAGE_UPSCALE_SCALE, 1)).factor,
        novelTypography = decodeNovelTypography(prefs[Keys.NOVEL_TYPOGRAPHY]),
        imageLoadConcurrency = prefs.getOrDefault(Keys.IMAGE_LOAD_CONCURRENCY, AppSettings.DEFAULT_IMAGE_CONCURRENCY)
            .coerceIn(AppSettings.MIN_IMAGE_CONCURRENCY, AppSettings.MAX_IMAGE_CONCURRENCY),
        backgroundSubscriptionSync = prefs.getOrDefault(Keys.BACKGROUND_SUBSCRIPTION_SYNC, true),
        privacyScreenSecure = prefs.getOrDefault(Keys.PRIVACY_SCREEN_SECURE, false),
        appLockEnabled = prefs.getOrDefault(Keys.APP_LOCK_ENABLED, false),
        appLockExplicitlyDisabled = prefs[Keys.APP_LOCK_ENABLED] == false,
        appLockTimeoutSeconds = prefs.getOrDefault(Keys.APP_LOCK_TIMEOUT_SECONDS, 0).coerceIn(0, 3600),
        hiddenSiteIds = prefs[Keys.HIDDEN_SITE_IDS].orEmpty().mapTo(linkedSetOf(), SiteId::of),
        incognitoMode = prefs.getOrDefault(Keys.INCOGNITO_MODE, false),
        incognitoSiteIds = normalizeIncognitoSiteIds(prefs[Keys.INCOGNITO_SITE_IDS].orEmpty()),
        webDavLastSyncAt = prefs.getOrDefault(Keys.WEBDAV_LAST_SYNC_AT, 0L).coerceAtLeast(0L),
        updateNotificationsEnabled = prefs.getOrDefault(Keys.UPDATE_NOTIFICATIONS_ENABLED, false),
        webDavAutoSync = decodeWebDavAutoSyncState(prefs[Keys.WEBDAV_AUTO_SYNC_STATE]),
        subtitleFontScale = prefs.getOrDefault(Keys.SUBTITLE_FONT_SCALE, AppSettings.DEFAULT_SUBTITLE_FONT_SCALE)
            .coerceIn(AppSettings.MIN_SUBTITLE_FONT_SCALE, AppSettings.MAX_SUBTITLE_FONT_SCALE),
        subtitleBottomMarginFraction = prefs.getOrDefault(
            Keys.SUBTITLE_BOTTOM_MARGIN_FRACTION,
            AppSettings.DEFAULT_SUBTITLE_BOTTOM_MARGIN_FRACTION,
        ).coerceIn(AppSettings.MIN_SUBTITLE_BOTTOM_MARGIN_FRACTION, AppSettings.MAX_SUBTITLE_BOTTOM_MARGIN_FRACTION),
        subtitleStrokeAlpha = prefs.getOrDefault(Keys.SUBTITLE_STROKE_ALPHA, AppSettings.DEFAULT_SUBTITLE_STROKE_ALPHA)
            .coerceIn(AppSettings.MIN_SUBTITLE_STROKE_ALPHA, AppSettings.MAX_SUBTITLE_STROKE_ALPHA),
        defaultResizeMode = prefs[Keys.DEFAULT_RESIZE_MODE]?.trim()?.takeIf(String::isNotEmpty)?.uppercase(Locale.ROOT)
            ?: AppSettings.DEFAULT_RESIZE_MODE,
        volumeBoostPercent = prefs.getOrDefault(Keys.VOLUME_BOOST_PERCENT, AppSettings.DEFAULT_VOLUME_BOOST_PERCENT)
            .coerceIn(AppSettings.MIN_VOLUME_BOOST_PERCENT, AppSettings.MAX_VOLUME_BOOST_PERCENT),
        seriesRetentionMaxChapters = prefs.getOrDefault(Keys.SERIES_RETENTION_MAX_CHAPTERS, 0).coerceAtLeast(0),
        autoDeleteReadChapters = prefs.getOrDefault(Keys.AUTO_DELETE_READ_CHAPTERS, false),
        novelFontFamily = prefs[Keys.NOVEL_FONT_FAMILY]?.trim()?.takeIf(String::isNotEmpty)
            ?: AppSettings.DEFAULT_NOVEL_FONT_FAMILY,
        novelPageAnimation = prefs[Keys.NOVEL_PAGE_ANIMATION]?.trim()?.takeIf(String::isNotEmpty)
            ?: AppSettings.DEFAULT_NOVEL_PAGE_ANIMATION,
        audioEqualizerEnabled = prefs.getOrDefault(Keys.AUDIO_EQUALIZER_ENABLED, false),
        audioEqualizerBands = prefs[Keys.AUDIO_EQUALIZER_BANDS]?.trim()?.takeIf(String::isNotEmpty) ?: "[]",
        audioPlaybackSpeed = prefs.getOrDefault(Keys.AUDIO_PLAYBACK_SPEED, 1.0f)
            .coerceIn(AppSettings.MIN_AUDIO_PLAYBACK_SPEED, AppSettings.MAX_AUDIO_PLAYBACK_SPEED),
        audioSeekStepSeconds = prefs.getOrDefault(Keys.AUDIO_SEEK_STEP_SECONDS, 15)
            .coerceIn(AppSettings.MIN_AUDIO_SEEK_STEP_SECONDS, AppSettings.MAX_AUDIO_SEEK_STEP_SECONDS),
    )
}

private fun <T : Any> Preferences.getOrDefault(key: Preferences.Key<T>, default: T): T = this[key] ?: default
