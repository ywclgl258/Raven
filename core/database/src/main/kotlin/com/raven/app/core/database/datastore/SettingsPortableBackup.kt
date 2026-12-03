package com.raven.app.core.database.datastore

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.DownloadViewPreferences
import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.ThemeMode
import java.util.Locale
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * Portable backup serialization / deserialization helpers for [SettingsDataStore].
 */
internal object SettingsPortableBackup {
    private val json = RavenTypeConverters.json

    fun mapPreferences(prefs: Preferences): AppSettings {
        val languages = linkedMapOf<SiteId, ComicLanguage>()
        val exploreFilters = linkedMapOf<SiteId, ExploreFilterState>()

        for ((key, rawValue) in prefs.asMap()) {
            val name = key.name
            val strValue = rawValue as? String ?: continue
            when {
                name.startsWith(SettingsDataStore.SITE_LANGUAGE_PREFIX) -> {
                    val rawSite = name.removePrefix(SettingsDataStore.SITE_LANGUAGE_PREFIX).trim()
                    if (rawSite.isNotEmpty()) {
                        val lang = ComicLanguage.entries.firstOrNull { it.name == strValue }
                        if (lang != null && lang != ComicLanguage.ALL) {
                            languages[SiteId.of(rawSite)] = lang
                        }
                    }
                }

                name.startsWith(SettingsDataStore.SITE_EXPLORE_FILTER_PREFIX) -> {
                    val rawSite = name.removePrefix(SettingsDataStore.SITE_EXPLORE_FILTER_PREFIX).trim()
                    if (rawSite.isNotEmpty() && strValue.isNotBlank()) {
                        runCatching {
                            json.decodeFromString(ExploreFilterState.serializer(), strValue)
                        }.getOrNull()?.takeUnless { it.isEmpty }?.let { filter ->
                            exploreFilters[SiteId.of(rawSite)] = filter
                        }
                    }
                }
            }
        }

        val activeSite = prefs[SettingsDataStore.Keys.ACTIVE_SITE_ID]
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let(SiteId::of)
            ?: AppSettings.DEFAULT_ACTIVE_SITE_ID

        val siteOpenCounts = decodeSiteOpenCounts(prefs[SettingsDataStore.Keys.SITE_OPEN_COUNTS])
        val sectionOpenCounts = decodeSectionOpenCounts(prefs[SettingsDataStore.Keys.SECTION_OPEN_COUNTS])

        val storage = SettingsDataStore.parseStorageLocationOrNull(prefs[SettingsDataStore.Keys.STORAGE_LOCATION])
            ?: StorageLocation.PRIVATE
        val pendingStorage = SettingsDataStore.parseStorageLocationOrNull(
            prefs[SettingsDataStore.Keys.PENDING_STORAGE_LOCATION],
        )

        val speed = (prefs[SettingsDataStore.Keys.DEFAULT_PLAYBACK_SPEED] ?: AppSettings.DEFAULT_PLAYBACK_SPEED)
            .coerceIn(AppSettings.MIN_PLAYBACK_SPEED, AppSettings.MAX_PLAYBACK_SPEED)

        val incognito = prefs[SettingsDataStore.Keys.INCOGNITO_MODE] ?: false
        val incognitoSites = SettingsDataStore.normalizeIncognitoSites(
            prefs[SettingsDataStore.Keys.INCOGNITO_SITE_IDS].orEmpty(),
        )

        return AppSettings(
            activeSiteId = activeSite,
            startupDefaultSiteId = prefs[SettingsDataStore.Keys.STARTUP_DEFAULT_SITE_ID]
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?.let(SiteId::of),
            pinnedSiteIds = SettingsDataStore.decodeSiteIdList(prefs[SettingsDataStore.Keys.PINNED_SITE_IDS]).distinct(),
            dynamicSiteSorting = prefs[SettingsDataStore.Keys.DYNAMIC_SITE_SORTING]
                ?: AppSettings.DEFAULT_DYNAMIC_SITE_SORTING,
            crossSearchSiteIds = SettingsDataStore.decodeSiteIdList(prefs[SettingsDataStore.Keys.CROSS_SEARCH_SITE_IDS]).distinct(),
            siteOpenCounts = siteOpenCounts,
            sectionOpenCounts = sectionOpenCounts,
            siteLanguages = languages,
            siteExploreFilters = exploreFilters,
            translateTags = prefs[SettingsDataStore.Keys.TRANSLATE_TAGS] ?: true,
            autoFullscreen = prefs[SettingsDataStore.Keys.AUTO_FULLSCREEN] ?: false,
            preferredQuality = prefs[SettingsDataStore.Keys.PREFERRED_QUALITY]
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: AppSettings.DEFAULT_PREFERRED_QUALITY,
            defaultPlaybackSpeed = speed,
            streamCacheEnabled = prefs[SettingsDataStore.Keys.STREAM_CACHE_ENABLED] ?: false,
            seekCacheEnabled = prefs[SettingsDataStore.Keys.SEEK_CACHE_ENABLED] ?: true,
            downloadUnmeteredOnly = prefs[SettingsDataStore.Keys.DOWNLOAD_UNMETERED_ONLY] ?: false,
            seriesAutoCacheCount = (prefs[SettingsDataStore.Keys.SERIES_AUTO_CACHE_COUNT] ?: 2).coerceIn(1, 5),
            offlineCleanup = OfflineAutoCleanupPolicy.fromDays(prefs[SettingsDataStore.Keys.OFFLINE_CLEANUP_DAYS]),
            downloadView = SettingsDataStore.decodeDownloadView(prefs[SettingsDataStore.Keys.DOWNLOAD_VIEW]),
            storageLocation = storage,
            pendingStorageLocation = pendingStorage,
            themeMode = decodeThemeMode(prefs[SettingsDataStore.Keys.THEME_MODE]) ?: ThemeMode.DARK,
            dynamicColorEnabled = prefs[SettingsDataStore.Keys.DYNAMIC_COLOR_ENABLED] ?: false,
            reduceTransparency = prefs[SettingsDataStore.Keys.REDUCE_TRANSPARENCY] ?: false,
            uiSoundEffectsEnabled = prefs[SettingsDataStore.Keys.UI_SOUND_EFFECTS_ENABLED] ?: true,
            autoUpdateCheck = prefs[SettingsDataStore.Keys.AUTO_UPDATE_CHECK] ?: true,
            siteSwitchTutorialSeen = prefs[SettingsDataStore.Keys.SITE_SWITCH_TUTORIAL_SEEN] ?: false,
            seenTutorials = SettingsDataStore.decodeStringSet(prefs[SettingsDataStore.Keys.SEEN_TUTORIALS]),
            tagDictAutoSync = prefs[SettingsDataStore.Keys.TAG_DICT_AUTO_SYNC] ?: true,
            tagDictEtag = prefs[SettingsDataStore.Keys.TAG_DICT_ETAG].orEmpty(),
            tagDictReleaseTag = prefs[SettingsDataStore.Keys.TAG_DICT_RELEASE_TAG].orEmpty(),
            tagDictUpdatedAt = prefs[SettingsDataStore.Keys.TAG_DICT_UPDATED_AT] ?: 0L,
            blockTagsGlobally = prefs[SettingsDataStore.Keys.BLOCK_TAGS_GLOBALLY] ?: true,
            blockedTermsEnabled = prefs[SettingsDataStore.Keys.BLOCKED_TERMS_ENABLED] ?: true,
            autoplayVideo = prefs[SettingsDataStore.Keys.AUTOPLAY_VIDEO] ?: true,
            autoContinueQueue = prefs[SettingsDataStore.Keys.AUTO_CONTINUE_QUEUE] ?: false,
            backgroundAudioPlayback = prefs[SettingsDataStore.Keys.BACKGROUND_AUDIO_PLAYBACK] ?: false,
            readerTapZonesEnabled = prefs[SettingsDataStore.Keys.READER_TAP_ZONES_ENABLED] ?: true,
            readerShowStatusBar = prefs[SettingsDataStore.Keys.READER_SHOW_STATUS_BAR] ?: false,
            readerPrefetchPages = (
                prefs[SettingsDataStore.Keys.READER_PREFETCH_PAGES]
                    ?: AppSettings.DEFAULT_READER_PREFETCH_PAGES
                ).coerceIn(AppSettings.MIN_READER_PREFETCH_PAGES, AppSettings.MAX_READER_PREFETCH_PAGES),
            readerMemoryBudgetMb = (
                prefs[SettingsDataStore.Keys.READER_MEMORY_BUDGET_MB]
                    ?: AppSettings.DEFAULT_READER_MEMORY_BUDGET_MB
                ).coerceIn(AppSettings.MIN_READER_MEMORY_BUDGET_MB, AppSettings.MAX_READER_MEMORY_BUDGET_MB),
            readerAutoSplitWidePages = prefs[SettingsDataStore.Keys.READER_AUTO_SPLIT_WIDE_PAGES] ?: false,
            imageLoadConcurrency = (
                prefs[SettingsDataStore.Keys.IMAGE_LOAD_CONCURRENCY]
                    ?: AppSettings.DEFAULT_IMAGE_CONCURRENCY
                ).coerceIn(AppSettings.MIN_IMAGE_CONCURRENCY, AppSettings.MAX_IMAGE_CONCURRENCY),
            backgroundSubscriptionSync = prefs[SettingsDataStore.Keys.BACKGROUND_SUBSCRIPTION_SYNC] ?: true,
            privacyScreenSecure = prefs[SettingsDataStore.Keys.PRIVACY_SCREEN_SECURE] ?: false,
            appLockEnabled = prefs[SettingsDataStore.Keys.APP_LOCK_ENABLED] ?: false,
            appLockExplicitlyDisabled = prefs[SettingsDataStore.Keys.APP_LOCK_ENABLED] == false,
            appLockTimeoutSeconds = (prefs[SettingsDataStore.Keys.APP_LOCK_TIMEOUT_SECONDS] ?: 0).coerceIn(0, 3600),
            hiddenSiteIds = prefs[SettingsDataStore.Keys.HIDDEN_SITE_IDS].orEmpty().mapTo(linkedSetOf(), SiteId::of),
            incognitoMode = incognito,
            incognitoSiteIds = incognitoSites,
            webDavLastSyncAt = (prefs[SettingsDataStore.Keys.WEBDAV_LAST_SYNC_AT] ?: 0L).coerceAtLeast(0L),
            updateNotificationsEnabled = prefs[SettingsDataStore.Keys.UPDATE_NOTIFICATIONS_ENABLED] ?: false,
            webDavAutoSync = prefs[SettingsDataStore.Keys.WEBDAV_AUTO_SYNC_STATE]?.let { encoded ->
                runCatching { json.decodeFromString(WebDavAutoSyncState.serializer(), encoded) }.getOrNull()
            } ?: WebDavAutoSyncState(),
            subtitleFontScale = (
                prefs[SettingsDataStore.Keys.SUBTITLE_FONT_SCALE]
                    ?: AppSettings.DEFAULT_SUBTITLE_FONT_SCALE
                ).coerceIn(AppSettings.MIN_SUBTITLE_FONT_SCALE, AppSettings.MAX_SUBTITLE_FONT_SCALE),
            subtitleBottomMarginFraction = (
                prefs[SettingsDataStore.Keys.SUBTITLE_BOTTOM_MARGIN_FRACTION]
                    ?: AppSettings.DEFAULT_SUBTITLE_BOTTOM_MARGIN_FRACTION
                ).coerceIn(
                AppSettings.MIN_SUBTITLE_BOTTOM_MARGIN_FRACTION,
                AppSettings.MAX_SUBTITLE_BOTTOM_MARGIN_FRACTION,
            ),
            subtitleStrokeAlpha = (
                prefs[SettingsDataStore.Keys.SUBTITLE_STROKE_ALPHA]
                    ?: AppSettings.DEFAULT_SUBTITLE_STROKE_ALPHA
                ).coerceIn(AppSettings.MIN_SUBTITLE_STROKE_ALPHA, AppSettings.MAX_SUBTITLE_STROKE_ALPHA),
            defaultResizeMode = prefs[SettingsDataStore.Keys.DEFAULT_RESIZE_MODE]
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?.uppercase(Locale.ROOT)
                ?: AppSettings.DEFAULT_RESIZE_MODE,
            volumeBoostPercent = (
                prefs[SettingsDataStore.Keys.VOLUME_BOOST_PERCENT]
                    ?: AppSettings.DEFAULT_VOLUME_BOOST_PERCENT
                ).coerceIn(AppSettings.MIN_VOLUME_BOOST_PERCENT, AppSettings.MAX_VOLUME_BOOST_PERCENT),
            seriesRetentionMaxChapters = (prefs[SettingsDataStore.Keys.SERIES_RETENTION_MAX_CHAPTERS] ?: 0)
                .coerceAtLeast(0),
            autoDeleteReadChapters = prefs[SettingsDataStore.Keys.AUTO_DELETE_READ_CHAPTERS] ?: false,
        )
    }

    private fun decodeThemeMode(raw: String?): ThemeMode? =
        ThemeMode.entries.firstOrNull { it.name == raw }

    fun buildPortableMap(
        current: AppSettings,
        legacyPortable: Map<String, String>,
    ): Map<String, String> = buildMap {
        put(SettingsDataStore.KEY_ACTIVE_SITE_ID, current.activeSiteId.value)
        current.startupDefaultSiteId?.value?.let { put(SettingsDataStore.KEY_STARTUP_DEFAULT_SITE_ID, it) }
        put(SettingsDataStore.KEY_PINNED_SITE_IDS, SettingsDataStore.encodeSiteIdList(current.pinnedSiteIds))
        put(SettingsDataStore.KEY_DYNAMIC_SITE_SORTING, current.dynamicSiteSorting.toString())
        put(SettingsDataStore.KEY_CROSS_SEARCH_SITE_IDS, SettingsDataStore.encodeSiteIdList(current.crossSearchSiteIds))
        if (current.hiddenSiteIds.isNotEmpty()) {
            put(
                SettingsDataStore.KEY_HIDDEN_SITE_IDS,
                SettingsDataStore.encodeSiteIdList(current.hiddenSiteIds.sortedBy { it.value }),
            )
        }
        if (current.incognitoSiteIds.isNotEmpty()) {
            put(
                SettingsDataStore.KEY_INCOGNITO_SITE_IDS,
                SettingsDataStore.encodeSiteIdList(current.incognitoSiteIds.sorted().map(SiteId::of)),
            )
        }
        put(SettingsDataStore.KEY_TRANSLATE_TAGS, current.translateTags.toString())
        put(SettingsDataStore.KEY_AUTO_FULLSCREEN, current.autoFullscreen.toString())
        put(SettingsDataStore.KEY_PREFERRED_QUALITY, current.preferredQuality)
        put(SettingsDataStore.KEY_DEFAULT_PLAYBACK_SPEED, current.defaultPlaybackSpeed.toString())
        put(SettingsDataStore.KEY_STREAM_CACHE_ENABLED, current.streamCacheEnabled.toString())
        put(SettingsDataStore.KEY_SEEK_CACHE_ENABLED, current.seekCacheEnabled.toString())
        put(SettingsDataStore.KEY_DOWNLOAD_UNMETERED_ONLY, current.downloadUnmeteredOnly.toString())
        put(SettingsDataStore.KEY_OFFLINE_CLEANUP_DAYS, current.offlineCleanup.days.toString())
        put(SettingsDataStore.KEY_SERIES_AUTO_CACHE_COUNT, current.seriesAutoCacheCount.toString())
        put(
            SettingsDataStore.KEY_DOWNLOAD_VIEW,
            json.encodeToString(DownloadViewPreferences.serializer(), current.downloadView),
        )
        put(SettingsDataStore.KEY_THEME_MODE, current.themeMode.name)
        put(SettingsDataStore.KEY_DYNAMIC_COLOR_ENABLED, current.dynamicColorEnabled.toString())
        put(SettingsDataStore.KEY_REDUCE_TRANSPARENCY, current.reduceTransparency.toString())
        put(SettingsDataStore.KEY_UI_SOUND_EFFECTS_ENABLED, current.uiSoundEffectsEnabled.toString())
        put(SettingsDataStore.KEY_AUTO_UPDATE_CHECK, current.autoUpdateCheck.toString())
        put(SettingsDataStore.KEY_TAG_DICT_AUTO_SYNC, current.tagDictAutoSync.toString())
        put(SettingsDataStore.KEY_BLOCK_TAGS_GLOBALLY, current.blockTagsGlobally.toString())
        put(SettingsDataStore.KEY_BLOCKED_TERMS_ENABLED, current.blockedTermsEnabled.toString())
        put(SettingsDataStore.KEY_AUTOPLAY_VIDEO, current.autoplayVideo.toString())
        put(SettingsDataStore.KEY_AUTO_CONTINUE_QUEUE, current.autoContinueQueue.toString())
        put(SettingsDataStore.KEY_BACKGROUND_AUDIO_PLAYBACK, current.backgroundAudioPlayback.toString())
        put(SettingsDataStore.KEY_READER_TAP_ZONES_ENABLED, current.readerTapZonesEnabled.toString())
        put(SettingsDataStore.KEY_READER_SHOW_STATUS_BAR, current.readerShowStatusBar.toString())
        put(SettingsDataStore.KEY_READER_PREFETCH_PAGES, current.readerPrefetchPages.toString())
        put(SettingsDataStore.KEY_READER_AUTO_SPLIT_WIDE_PAGES, current.readerAutoSplitWidePages.toString())
        put(SettingsDataStore.KEY_BACKGROUND_SUBSCRIPTION_SYNC, current.backgroundSubscriptionSync.toString())
        put(SettingsDataStore.KEY_SUBTITLE_FONT_SCALE, current.subtitleFontScale.toString())
        put(SettingsDataStore.KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION, current.subtitleBottomMarginFraction.toString())
        put(SettingsDataStore.KEY_SUBTITLE_STROKE_ALPHA, current.subtitleStrokeAlpha.toString())
        put(SettingsDataStore.KEY_DEFAULT_RESIZE_MODE, current.defaultResizeMode)
        put(SettingsDataStore.KEY_VOLUME_BOOST_PERCENT, current.volumeBoostPercent.toString())
        put(SettingsDataStore.KEY_SERIES_RETENTION_MAX_CHAPTERS, current.seriesRetentionMaxChapters.toString())
        put(SettingsDataStore.KEY_AUTO_DELETE_READ_CHAPTERS, current.autoDeleteReadChapters.toString())
        legacyPortable.forEach { (k, v) -> put(k, v) }
    }

    fun applyPortableEntries(prefs: MutablePreferences, settingsMap: Map<String, String>) {
        settingsMap[SettingsDataStore.KEY_ACTIVE_SITE_ID]?.trim()?.takeIf(String::isNotEmpty)?.let { raw ->
            prefs[SettingsDataStore.Keys.ACTIVE_SITE_ID] = SiteId.of(raw).value
        }
        settingsMap[SettingsDataStore.KEY_STARTUP_DEFAULT_SITE_ID]?.let { raw ->
            val normalized = raw.trim()
            if (normalized.isEmpty()) {
                prefs.remove(SettingsDataStore.Keys.STARTUP_DEFAULT_SITE_ID)
            } else {
                prefs[SettingsDataStore.Keys.STARTUP_DEFAULT_SITE_ID] = SiteId.of(normalized).value
            }
        }
        settingsMap[SettingsDataStore.KEY_PINNED_SITE_IDS]?.let { raw ->
            prefs[SettingsDataStore.Keys.PINNED_SITE_IDS] =
                SettingsDataStore.encodeSiteIdList(SettingsDataStore.decodeSiteIdList(raw).distinct())
        }
        settingsMap[SettingsDataStore.KEY_DYNAMIC_SITE_SORTING]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.DYNAMIC_SITE_SORTING] = it
        }
        settingsMap[SettingsDataStore.KEY_CROSS_SEARCH_SITE_IDS]?.let { raw ->
            prefs[SettingsDataStore.Keys.CROSS_SEARCH_SITE_IDS] =
                SettingsDataStore.encodeSiteIdList(SettingsDataStore.decodeSiteIdList(raw).distinct())
        }
        settingsMap[SettingsDataStore.KEY_INCOGNITO_SITE_IDS]?.let { raw ->
            prefs[SettingsDataStore.Keys.INCOGNITO_SITE_IDS] =
                SettingsDataStore.decodeSiteIdList(raw).mapTo(linkedSetOf()) { it.value }
        }
        settingsMap[SettingsDataStore.KEY_TRANSLATE_TAGS]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.TRANSLATE_TAGS] = it
        }
        settingsMap[SettingsDataStore.KEY_AUTO_FULLSCREEN]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.AUTO_FULLSCREEN] = it
        }
        settingsMap[SettingsDataStore.KEY_PREFERRED_QUALITY]?.trim()?.takeIf(String::isNotEmpty)?.let {
            prefs[SettingsDataStore.Keys.PREFERRED_QUALITY] = it
        }
        settingsMap[SettingsDataStore.KEY_DEFAULT_PLAYBACK_SPEED]?.toFloatOrNull()?.let { speed ->
            prefs[SettingsDataStore.Keys.DEFAULT_PLAYBACK_SPEED] = speed.coerceIn(
                AppSettings.MIN_PLAYBACK_SPEED,
                AppSettings.MAX_PLAYBACK_SPEED,
            )
        }
        settingsMap[SettingsDataStore.KEY_STREAM_CACHE_ENABLED]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.STREAM_CACHE_ENABLED] = it
        }
        settingsMap[SettingsDataStore.KEY_SEEK_CACHE_ENABLED]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.SEEK_CACHE_ENABLED] = it
        }
        settingsMap[SettingsDataStore.KEY_DOWNLOAD_UNMETERED_ONLY]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.DOWNLOAD_UNMETERED_ONLY] = it
        }
        settingsMap[SettingsDataStore.KEY_OFFLINE_CLEANUP_DAYS]?.toIntOrNull()?.let { days ->
            prefs[SettingsDataStore.Keys.OFFLINE_CLEANUP_DAYS] = OfflineAutoCleanupPolicy.fromDays(days).days
        }
        settingsMap[SettingsDataStore.KEY_SERIES_AUTO_CACHE_COUNT]?.toIntOrNull()?.let { count ->
            prefs[SettingsDataStore.Keys.SERIES_AUTO_CACHE_COUNT] = count.coerceIn(1, 5)
        }
        settingsMap[SettingsDataStore.KEY_DOWNLOAD_VIEW]?.let { raw ->
            prefs[SettingsDataStore.Keys.DOWNLOAD_VIEW] = json.encodeToString(
                DownloadViewPreferences.serializer(),
                SettingsDataStore.decodeDownloadView(raw),
            )
        }
        decodeThemeMode(settingsMap[SettingsDataStore.KEY_THEME_MODE])?.let {
            prefs[SettingsDataStore.Keys.THEME_MODE] = it.name
        }
        settingsMap[SettingsDataStore.KEY_DYNAMIC_COLOR_ENABLED]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.DYNAMIC_COLOR_ENABLED] = it
        }
        settingsMap[SettingsDataStore.KEY_REDUCE_TRANSPARENCY]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.REDUCE_TRANSPARENCY] = it
        }
        settingsMap[SettingsDataStore.KEY_UI_SOUND_EFFECTS_ENABLED]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.UI_SOUND_EFFECTS_ENABLED] = it
        }
        settingsMap[SettingsDataStore.KEY_AUTO_UPDATE_CHECK]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.AUTO_UPDATE_CHECK] = it
        }
        settingsMap[SettingsDataStore.KEY_TAG_DICT_AUTO_SYNC]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.TAG_DICT_AUTO_SYNC] = it
        }
        settingsMap[SettingsDataStore.KEY_BLOCK_TAGS_GLOBALLY]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.BLOCK_TAGS_GLOBALLY] = it
        }
        settingsMap[SettingsDataStore.KEY_BLOCKED_TERMS_ENABLED]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.BLOCKED_TERMS_ENABLED] = it
        }
        settingsMap[SettingsDataStore.KEY_AUTOPLAY_VIDEO]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.AUTOPLAY_VIDEO] = it
        }
        settingsMap[SettingsDataStore.KEY_AUTO_CONTINUE_QUEUE]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.AUTO_CONTINUE_QUEUE] = it
        }
        settingsMap[SettingsDataStore.KEY_BACKGROUND_AUDIO_PLAYBACK]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.BACKGROUND_AUDIO_PLAYBACK] = it
        }
        settingsMap[SettingsDataStore.KEY_READER_TAP_ZONES_ENABLED]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.READER_TAP_ZONES_ENABLED] = it
        }
        settingsMap[SettingsDataStore.KEY_READER_SHOW_STATUS_BAR]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.READER_SHOW_STATUS_BAR] = it
        }
        settingsMap[SettingsDataStore.KEY_READER_PREFETCH_PAGES]?.toIntOrNull()?.let { pages ->
            prefs[SettingsDataStore.Keys.READER_PREFETCH_PAGES] = pages.coerceIn(
                AppSettings.MIN_READER_PREFETCH_PAGES,
                AppSettings.MAX_READER_PREFETCH_PAGES,
            )
        }
        settingsMap[SettingsDataStore.KEY_READER_AUTO_SPLIT_WIDE_PAGES]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.READER_AUTO_SPLIT_WIDE_PAGES] = it
        }
        settingsMap[SettingsDataStore.KEY_BACKGROUND_SUBSCRIPTION_SYNC]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.BACKGROUND_SUBSCRIPTION_SYNC] = it
        }
        settingsMap[SettingsDataStore.KEY_SUBTITLE_FONT_SCALE]?.toFloatOrNull()?.let { scale ->
            prefs[SettingsDataStore.Keys.SUBTITLE_FONT_SCALE] = scale.coerceIn(
                AppSettings.MIN_SUBTITLE_FONT_SCALE,
                AppSettings.MAX_SUBTITLE_FONT_SCALE,
            )
        }
        settingsMap[SettingsDataStore.KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION]?.toFloatOrNull()?.let { margin ->
            prefs[SettingsDataStore.Keys.SUBTITLE_BOTTOM_MARGIN_FRACTION] = margin.coerceIn(
                AppSettings.MIN_SUBTITLE_BOTTOM_MARGIN_FRACTION,
                AppSettings.MAX_SUBTITLE_BOTTOM_MARGIN_FRACTION,
            )
        }
        settingsMap[SettingsDataStore.KEY_SUBTITLE_STROKE_ALPHA]?.toFloatOrNull()?.let { alpha ->
            prefs[SettingsDataStore.Keys.SUBTITLE_STROKE_ALPHA] = alpha.coerceIn(
                AppSettings.MIN_SUBTITLE_STROKE_ALPHA,
                AppSettings.MAX_SUBTITLE_STROKE_ALPHA,
            )
        }
        settingsMap[SettingsDataStore.KEY_DEFAULT_RESIZE_MODE]?.trim()?.takeIf(String::isNotEmpty)?.let { mode ->
            prefs[SettingsDataStore.Keys.DEFAULT_RESIZE_MODE] = mode.uppercase()
        }
        settingsMap[SettingsDataStore.KEY_VOLUME_BOOST_PERCENT]?.toIntOrNull()?.let { percent ->
            prefs[SettingsDataStore.Keys.VOLUME_BOOST_PERCENT] = percent.coerceIn(
                AppSettings.MIN_VOLUME_BOOST_PERCENT,
                AppSettings.MAX_VOLUME_BOOST_PERCENT,
            )
        }
        settingsMap[SettingsDataStore.KEY_SERIES_RETENTION_MAX_CHAPTERS]?.toIntOrNull()?.let { chapters ->
            prefs[SettingsDataStore.Keys.SERIES_RETENTION_MAX_CHAPTERS] = chapters.coerceAtLeast(0)
        }
        settingsMap[SettingsDataStore.KEY_AUTO_DELETE_READ_CHAPTERS]?.toBooleanStrictOrNull()?.let {
            prefs[SettingsDataStore.Keys.AUTO_DELETE_READ_CHAPTERS] = it
        }
    }

    fun applyLegacyPortableEntries(prefs: MutablePreferences, settingsMap: Map<String, String>) {
        val legacyPortable = linkedMapOf<String, String>()
        settingsMap["auto_download"]?.let { raw ->
            raw.toBooleanStrictOrNull()?.let { legacyPortable["auto_download"] = it.toString() }
        }
        settingsMap.forEach { (key, value) ->
            if (key.startsWith("legacy_subscription_order_")) {
                val sitePart = key.removePrefix("legacy_subscription_order_")
                if (sitePart.isNotBlank() && sitePart.all { it.isLetterOrDigit() || it == '-' || it == '_' } &&
                    value in setOf("SUBSCRIBED", "INTERLEAVED", "TITLE")
                ) {
                    legacyPortable[key] = value
                }
            }
        }
        if (legacyPortable.isEmpty()) {
            prefs.remove(SettingsDataStore.Keys.LEGACY_PORTABLE_SETTINGS)
        } else {
            prefs[SettingsDataStore.Keys.LEGACY_PORTABLE_SETTINGS] = json.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                legacyPortable,
            )
        }
    }
}
