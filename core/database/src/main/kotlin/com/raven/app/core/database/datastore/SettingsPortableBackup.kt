package com.raven.app.core.database.datastore

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.common.PortableSiteIds
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.datastore.SettingsSerialization.decodeDownloadView
import com.raven.app.core.database.datastore.SettingsSerialization.decodeLegacyPortableSettings
import com.raven.app.core.database.datastore.SettingsSerialization.decodeNovelTypography
import com.raven.app.core.database.datastore.SettingsSerialization.decodeSiteId
import com.raven.app.core.database.datastore.SettingsSerialization.decodeSiteIdList
import com.raven.app.core.database.datastore.SettingsSerialization.decodeThemeMode
import com.raven.app.core.database.datastore.SettingsSerialization.encodeDownloadView
import com.raven.app.core.database.datastore.SettingsSerialization.encodeLegacyPortableSettings
import com.raven.app.core.database.datastore.SettingsSerialization.encodeNovelTypography
import com.raven.app.core.database.datastore.SettingsSerialization.encodeSiteIdList
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.SiteId

/** Exports the portable settings and applies them within the caller's DataStore edit. */
internal object SettingsPortableBackup {
    private const val LEGACY_AUTO_DOWNLOAD = "auto_download"
    const val LEGACY_ORDER_PREFIX = "legacy_subscription_order_"
    private val legacyOrders = setOf("SUBSCRIBED", "INTERLEAVED", "TITLE")

    val keys: Set<String> = setOf(
        Keys.KEY_ACTIVE_SITE_ID,
        Keys.KEY_STARTUP_DEFAULT_SITE_ID,
        Keys.KEY_PINNED_SITE_IDS,
        Keys.KEY_DYNAMIC_SITE_SORTING,
        Keys.KEY_CROSS_SEARCH_SITE_IDS,
        Keys.KEY_HIDDEN_SITE_IDS,
        Keys.KEY_INCOGNITO_SITE_IDS,
        Keys.KEY_TRANSLATE_TAGS,
        Keys.KEY_AUTO_FULLSCREEN,
        Keys.KEY_PREFERRED_QUALITY,
        Keys.KEY_DEFAULT_PLAYBACK_SPEED,
        Keys.KEY_STREAM_CACHE_ENABLED,
        Keys.KEY_SEEK_CACHE_ENABLED,
        Keys.KEY_DOWNLOAD_UNMETERED_ONLY,
        Keys.KEY_OFFLINE_CLEANUP_DAYS,
        Keys.KEY_SERIES_AUTO_CACHE_COUNT,
        Keys.KEY_DOWNLOAD_VIEW,
        Keys.KEY_THEME_MODE,
        Keys.KEY_DYNAMIC_COLOR_ENABLED,
        Keys.KEY_REDUCE_TRANSPARENCY,
        Keys.KEY_UI_SOUND_EFFECTS_ENABLED,
        Keys.KEY_REDUCE_MOTION,
        Keys.KEY_HAPTIC_FEEDBACK,
        Keys.KEY_RAIL_EXTENDED,
        Keys.KEY_AUTO_UPDATE_CHECK,
        Keys.KEY_TAG_DICT_AUTO_SYNC,
        Keys.KEY_BLOCK_TAGS_GLOBALLY,
        Keys.KEY_BLOCKED_TERMS_ENABLED,
        Keys.KEY_AUTOPLAY_VIDEO,
        Keys.KEY_AUTO_CONTINUE_QUEUE,
        Keys.KEY_BACKGROUND_AUDIO_PLAYBACK,
        Keys.KEY_READER_TAP_ZONES_ENABLED,
        Keys.KEY_READER_SHOW_STATUS_BAR,
        Keys.KEY_READER_PREFETCH_PAGES,
        Keys.KEY_READER_AUTO_SPLIT_WIDE_PAGES,
        Keys.KEY_READER_IMAGE_UPSCALE_SCALE,
        Keys.KEY_NOVEL_TYPOGRAPHY,
        Keys.KEY_BACKGROUND_SUBSCRIPTION_SYNC,
        Keys.KEY_SUBTITLE_FONT_SCALE,
        Keys.KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION,
        Keys.KEY_SUBTITLE_STROKE_ALPHA,
        Keys.KEY_DEFAULT_RESIZE_MODE,
        Keys.KEY_VOLUME_BOOST_PERCENT,
        Keys.KEY_SERIES_RETENTION_MAX_CHAPTERS,
        Keys.KEY_AUTO_DELETE_READ_CHAPTERS,
    ) + SettingsAudioNovelBackup.keys

    fun readSnapshot(prefs: Preferences, installState: RavenInstallState): Pair<AppSettings, Map<String, String>> {
        val legacy = decodeLegacyPortableSettings(prefs[Keys.LEGACY_PORTABLE_SETTINGS])
        val current = mapSettingsSnapshot(prefs, installState)
        return current to buildPortableMap(current, legacy)
    }

    fun applyRestore(
        prefs: MutablePreferences,
        restoreId: String?,
        snapshot: () -> Pair<Map<String, String>, Map<SiteId, ComicLanguage>>,
    ) {
        if (restoreId != null && prefs[Keys.APPLIED_RESTORE_ID] == restoreId) return

        val (settingsMap, siteLanguages) = snapshot()
        PortableSiteIds.requireValid(settingsMap)
        applyPortableEntries(prefs, settingsMap)
        applyLegacyPortableEntries(prefs, settingsMap)
        settingsMap[Keys.KEY_HIDDEN_SITE_IDS]?.let { prefs.mergeHiddenSites(decodeSiteIdList(it)) }
        siteLanguages.forEach { (siteId, language) -> prefs.writeSiteLanguage(siteId, language) }
        if (restoreId != null) prefs[Keys.APPLIED_RESTORE_ID] = restoreId
    }

    private fun buildPortableMap(
        current: AppSettings,
        legacy: Map<String, String>,
    ): Map<String, String> = buildMap {
        put(Keys.KEY_ACTIVE_SITE_ID, current.activeSiteId.value)
        current.startupDefaultSiteId?.value?.let { put(Keys.KEY_STARTUP_DEFAULT_SITE_ID, it) }
        put(Keys.KEY_PINNED_SITE_IDS, encodeSiteIdList(current.pinnedSiteIds))
        put(Keys.KEY_DYNAMIC_SITE_SORTING, current.dynamicSiteSorting.toString())
        put(Keys.KEY_CROSS_SEARCH_SITE_IDS, encodeSiteIdList(current.crossSearchSiteIds))
        if (current.hiddenSiteIds.isNotEmpty()) {
            put(Keys.KEY_HIDDEN_SITE_IDS, encodeSiteIdList(current.hiddenSiteIds.sortedBy { it.value }))
        }
        if (current.incognitoSiteIds.isNotEmpty()) {
            put(Keys.KEY_INCOGNITO_SITE_IDS, encodeSiteIdList(current.incognitoSiteIds.sorted().map(SiteId::of)))
        }
        put(Keys.KEY_TRANSLATE_TAGS, current.translateTags.toString())
        put(Keys.KEY_AUTO_FULLSCREEN, current.autoFullscreen.toString())
        put(Keys.KEY_PREFERRED_QUALITY, current.preferredQuality)
        put(Keys.KEY_DEFAULT_PLAYBACK_SPEED, current.defaultPlaybackSpeed.toString())
        put(Keys.KEY_STREAM_CACHE_ENABLED, current.streamCacheEnabled.toString())
        put(Keys.KEY_SEEK_CACHE_ENABLED, current.seekCacheEnabled.toString())
        put(Keys.KEY_DOWNLOAD_UNMETERED_ONLY, current.downloadUnmeteredOnly.toString())
        put(Keys.KEY_OFFLINE_CLEANUP_DAYS, current.offlineCleanup.days.toString())
        put(Keys.KEY_SERIES_AUTO_CACHE_COUNT, current.seriesAutoCacheCount.toString())
        put(Keys.KEY_DOWNLOAD_VIEW, encodeDownloadView(current.downloadView))
        put(Keys.KEY_THEME_MODE, current.themeMode.name)
        put(Keys.KEY_DYNAMIC_COLOR_ENABLED, current.dynamicColorEnabled.toString())
        put(Keys.KEY_REDUCE_TRANSPARENCY, current.reduceTransparency.toString())
        put(Keys.KEY_UI_SOUND_EFFECTS_ENABLED, current.uiSoundEffectsEnabled.toString())
        put(Keys.KEY_REDUCE_MOTION, current.reduceMotion.toString())
        put(Keys.KEY_HAPTIC_FEEDBACK, current.hapticFeedbackEnabled.toString())
        put(Keys.KEY_RAIL_EXTENDED, current.railExtended.toString())
        put(Keys.KEY_AUTO_UPDATE_CHECK, current.autoUpdateCheck.toString())
        put(Keys.KEY_TAG_DICT_AUTO_SYNC, current.tagDictAutoSync.toString())
        put(Keys.KEY_BLOCK_TAGS_GLOBALLY, current.blockTagsGlobally.toString())
        put(Keys.KEY_BLOCKED_TERMS_ENABLED, current.blockedTermsEnabled.toString())
        put(Keys.KEY_AUTOPLAY_VIDEO, current.autoplayVideo.toString())
        put(Keys.KEY_AUTO_CONTINUE_QUEUE, current.autoContinueQueue.toString())
        put(Keys.KEY_BACKGROUND_AUDIO_PLAYBACK, current.backgroundAudioPlayback.toString())
        put(Keys.KEY_READER_TAP_ZONES_ENABLED, current.readerTapZonesEnabled.toString())
        put(Keys.KEY_READER_SHOW_STATUS_BAR, current.readerShowStatusBar.toString())
        put(Keys.KEY_READER_PREFETCH_PAGES, current.readerPrefetchPages.toString())
        put(Keys.KEY_READER_AUTO_SPLIT_WIDE_PAGES, current.readerAutoSplitWidePages.toString())
        put(Keys.KEY_READER_IMAGE_UPSCALE_SCALE, current.readerImageUpscaleScale.toString())
        put(Keys.KEY_NOVEL_TYPOGRAPHY, encodeNovelTypography(current.novelTypography))
        put(Keys.KEY_BACKGROUND_SUBSCRIPTION_SYNC, current.backgroundSubscriptionSync.toString())
        put(Keys.KEY_SUBTITLE_FONT_SCALE, current.subtitleFontScale.toString())
        put(Keys.KEY_SUBTITLE_BOTTOM_MARGIN_FRACTION, current.subtitleBottomMarginFraction.toString())
        put(Keys.KEY_SUBTITLE_STROKE_ALPHA, current.subtitleStrokeAlpha.toString())
        put(Keys.KEY_DEFAULT_RESIZE_MODE, current.defaultResizeMode)
        put(Keys.KEY_VOLUME_BOOST_PERCENT, current.volumeBoostPercent.toString())
        put(Keys.KEY_SERIES_RETENTION_MAX_CHAPTERS, current.seriesRetentionMaxChapters.toString())
        put(Keys.KEY_AUTO_DELETE_READ_CHAPTERS, current.autoDeleteReadChapters.toString())
        putAll(SettingsAudioNovelBackup.encode(current))
        putAll(legacy)
    }

    private fun applyPortableEntries(prefs: MutablePreferences, settingsMap: Map<String, String>) {
        fun <T> restore(key: Preferences.Key<T>, decode: (String) -> T?) {
            val value = settingsMap[key.name]?.let(decode) ?: return
            prefs[key] = value
        }

        fun restoreBoolean(key: Preferences.Key<Boolean>) {
            restore(key, String::toBooleanStrictOrNull)
        }

        restore(Keys.ACTIVE_SITE_ID) { decodeSiteId(it)?.value }
        settingsMap[Keys.KEY_STARTUP_DEFAULT_SITE_ID]?.let { raw ->
            val siteId = decodeSiteId(raw)
            if (siteId == null) prefs.remove(Keys.STARTUP_DEFAULT_SITE_ID)
            else prefs[Keys.STARTUP_DEFAULT_SITE_ID] = siteId.value
        }
        restore(Keys.PINNED_SITE_IDS) { encodeSiteIdList(decodeSiteIdList(it).distinct()) }
        restoreBoolean(Keys.DYNAMIC_SITE_SORTING)
        restore(Keys.CROSS_SEARCH_SITE_IDS) { encodeSiteIdList(decodeSiteIdList(it).distinct()) }
        restore(Keys.INCOGNITO_SITE_IDS) { decodeSiteIdList(it).mapTo(linkedSetOf()) { site -> site.value } }
        restoreBoolean(Keys.TRANSLATE_TAGS)
        restoreBoolean(Keys.AUTO_FULLSCREEN)
        restore(Keys.PREFERRED_QUALITY) { it.trim().takeIf(String::isNotEmpty) }
        restore(Keys.DEFAULT_PLAYBACK_SPEED) {
            it.toFloatOrNull()?.coerceIn(AppSettings.MIN_PLAYBACK_SPEED, AppSettings.MAX_PLAYBACK_SPEED)
        }
        restoreBoolean(Keys.STREAM_CACHE_ENABLED)
        restoreBoolean(Keys.SEEK_CACHE_ENABLED)
        restoreBoolean(Keys.DOWNLOAD_UNMETERED_ONLY)
        restore(Keys.OFFLINE_CLEANUP_DAYS) { it.toIntOrNull()?.let { days -> OfflineAutoCleanupPolicy.fromDays(days).days } }
        restore(Keys.SERIES_AUTO_CACHE_COUNT) { it.toIntOrNull()?.coerceIn(1, 5) }
        restore(Keys.DOWNLOAD_VIEW) { encodeDownloadView(decodeDownloadView(it)) }
        restore(Keys.THEME_MODE) { decodeThemeMode(it)?.name }
        restoreBoolean(Keys.DYNAMIC_COLOR_ENABLED)
        restoreBoolean(Keys.REDUCE_TRANSPARENCY)
        restoreBoolean(Keys.UI_SOUND_EFFECTS_ENABLED)
        restoreBoolean(Keys.REDUCE_MOTION)
        restoreBoolean(Keys.HAPTIC_FEEDBACK)
        restoreBoolean(Keys.RAIL_EXTENDED)
        restoreBoolean(Keys.AUTO_UPDATE_CHECK)
        restoreBoolean(Keys.TAG_DICT_AUTO_SYNC)
        restoreBoolean(Keys.BLOCK_TAGS_GLOBALLY)
        restoreBoolean(Keys.BLOCKED_TERMS_ENABLED)
        restoreBoolean(Keys.AUTOPLAY_VIDEO)
        restoreBoolean(Keys.AUTO_CONTINUE_QUEUE)
        restoreBoolean(Keys.BACKGROUND_AUDIO_PLAYBACK)
        restoreBoolean(Keys.READER_TAP_ZONES_ENABLED)
        restoreBoolean(Keys.READER_SHOW_STATUS_BAR)
        restore(Keys.READER_PREFETCH_PAGES) {
            it.toIntOrNull()?.coerceIn(AppSettings.MIN_READER_PREFETCH_PAGES, AppSettings.MAX_READER_PREFETCH_PAGES)
        }
        restoreBoolean(Keys.READER_AUTO_SPLIT_WIDE_PAGES)
        restore(Keys.READER_IMAGE_UPSCALE_SCALE) { it.toIntOrNull()?.let { f -> ImageUpscaleMode.fromFactor(f).factor } }
        restore(Keys.NOVEL_TYPOGRAPHY) { raw -> decodeNovelTypography(raw).let(::encodeNovelTypography) }
        restoreBoolean(Keys.BACKGROUND_SUBSCRIPTION_SYNC)
        restore(Keys.SUBTITLE_FONT_SCALE) {
            it.toFloatOrNull()?.coerceIn(AppSettings.MIN_SUBTITLE_FONT_SCALE, AppSettings.MAX_SUBTITLE_FONT_SCALE)
        }
        restore(Keys.SUBTITLE_BOTTOM_MARGIN_FRACTION) {
            it.toFloatOrNull()?.coerceIn(
                AppSettings.MIN_SUBTITLE_BOTTOM_MARGIN_FRACTION,
                AppSettings.MAX_SUBTITLE_BOTTOM_MARGIN_FRACTION,
            )
        }
        restore(Keys.SUBTITLE_STROKE_ALPHA) {
            it.toFloatOrNull()?.coerceIn(AppSettings.MIN_SUBTITLE_STROKE_ALPHA, AppSettings.MAX_SUBTITLE_STROKE_ALPHA)
        }
        restore(Keys.DEFAULT_RESIZE_MODE) { it.trim().takeIf(String::isNotEmpty)?.uppercase() }
        restore(Keys.VOLUME_BOOST_PERCENT) {
            it.toIntOrNull()?.coerceIn(AppSettings.MIN_VOLUME_BOOST_PERCENT, AppSettings.MAX_VOLUME_BOOST_PERCENT)
        }
        restore(Keys.SERIES_RETENTION_MAX_CHAPTERS) { it.toIntOrNull()?.coerceAtLeast(0) }
        restoreBoolean(Keys.AUTO_DELETE_READ_CHAPTERS)
        SettingsAudioNovelBackup.apply(prefs, settingsMap, ::restore, ::restore, ::restore, ::restoreBoolean)
    }

    private fun applyLegacyPortableEntries(prefs: MutablePreferences, settingsMap: Map<String, String>) {
        val legacy = buildMap {
            settingsMap[LEGACY_AUTO_DOWNLOAD]?.toBooleanStrictOrNull()?.let { put(LEGACY_AUTO_DOWNLOAD, it.toString()) }
            for ((key, value) in settingsMap) {
                if (!key.startsWith(LEGACY_ORDER_PREFIX) || value !in legacyOrders) continue
                val site = key.removePrefix(LEGACY_ORDER_PREFIX)
                if (site.isNotBlank() && site.all { it.isLetterOrDigit() || it == '-' || it == '_' }) put(key, value)
            }
        }
        if (legacy.isEmpty()) prefs.remove(Keys.LEGACY_PORTABLE_SETTINGS)
        else prefs[Keys.LEGACY_PORTABLE_SETTINGS] = encodeLegacyPortableSettings(legacy)
    }
}
