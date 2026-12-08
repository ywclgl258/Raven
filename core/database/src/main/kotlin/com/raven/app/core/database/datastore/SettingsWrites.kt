package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.datastore.SettingsSerialization.decodeDownloadView
import com.raven.app.core.database.datastore.SettingsSerialization.decodeSiteIdList
import com.raven.app.core.database.datastore.SettingsSerialization.decodeStringSet
import com.raven.app.core.database.datastore.SettingsSerialization.encodeDownloadView
import com.raven.app.core.database.datastore.SettingsSerialization.encodeNovelTypography
import com.raven.app.core.database.datastore.SettingsSerialization.encodeSiteIdList
import com.raven.app.core.database.datastore.SettingsSerialization.encodeStringSet
import com.raven.app.core.database.datastore.SettingsSerialization.encodeWebDavAutoSyncState
import com.raven.app.core.database.datastore.SettingsSerialization.parseStorageLocationOrNull
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.model.DownloadViewPreferences
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.database.model.WebDavAutoSyncState
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import java.util.Locale

/** Typed writes and read-modify-write operations for persisted app settings. */
internal class SettingsWrites(private val store: DataStore<Preferences>) {
    suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        store.edit { prefs -> prefs[key] = value }
    }

    suspend fun setStartupDefaultSiteId(siteId: SiteId?) {
        store.edit { prefs ->
            if (siteId == null) prefs.remove(Keys.STARTUP_DEFAULT_SITE_ID)
            else prefs[Keys.STARTUP_DEFAULT_SITE_ID] = siteId.value
        }
    }

    suspend fun setSiteIds(key: Preferences.Key<String>, siteIds: List<SiteId>) =
        set(key, encodeSiteIdList(siteIds.distinct()))

    suspend fun togglePinnedSite(siteId: SiteId): List<SiteId> {
        var result: List<SiteId> = emptyList()
        store.edit { prefs ->
            val current = decodeSiteIdList(prefs[Keys.PINNED_SITE_IDS])
            val next = if (siteId in current) current - siteId else current + siteId
            prefs[Keys.PINNED_SITE_IDS] = encodeSiteIdList(next)
            result = next
        }
        return result
    }

    suspend fun setSiteLanguage(siteId: SiteId, language: ComicLanguage) {
        store.edit { prefs -> prefs.writeSiteLanguage(siteId, language) }
    }

    suspend fun updateDownloadView(change: (DownloadViewPreferences) -> DownloadViewPreferences) {
        store.edit { prefs ->
            val current = decodeDownloadView(prefs[Keys.DOWNLOAD_VIEW])
            prefs[Keys.DOWNLOAD_VIEW] = encodeDownloadView(change(current))
        }
    }

    suspend fun applyPendingStorageLocation(): StorageLocation? {
        var applied: StorageLocation? = null
        store.edit { prefs ->
            val pending = parseStorageLocationOrNull(prefs[Keys.PENDING_STORAGE_LOCATION]) ?: return@edit
            prefs[Keys.STORAGE_LOCATION] = pending.name
            prefs[Keys.PENDING_STORAGE_LOCATION] = ""
            applied = pending
        }
        return applied
    }

    suspend fun setTagDictSyncState(etag: String, releaseTag: String, updatedAt: Long) {
        store.edit { prefs ->
            prefs[Keys.TAG_DICT_ETAG] = etag.trim()
            prefs[Keys.TAG_DICT_RELEASE_TAG] = releaseTag.trim()
            prefs[Keys.TAG_DICT_UPDATED_AT] = updatedAt.coerceAtLeast(0L)
        }
    }

    suspend fun setPreferredQuality(quality: String) =
        set(Keys.PREFERRED_QUALITY, quality.trim().ifBlank { AppSettings.DEFAULT_PREFERRED_QUALITY })

    suspend fun setDefaultPlaybackSpeed(speed: Float) = set(
        Keys.DEFAULT_PLAYBACK_SPEED,
        speed.coerceIn(AppSettings.MIN_PLAYBACK_SPEED, AppSettings.MAX_PLAYBACK_SPEED),
    )

    suspend fun setSubtitleFontScale(scale: Float) = set(
        Keys.SUBTITLE_FONT_SCALE,
        scale.coerceIn(AppSettings.MIN_SUBTITLE_FONT_SCALE, AppSettings.MAX_SUBTITLE_FONT_SCALE),
    )

    suspend fun setSubtitleBottomMarginFraction(fraction: Float) = set(
        Keys.SUBTITLE_BOTTOM_MARGIN_FRACTION,
        fraction.coerceIn(AppSettings.MIN_SUBTITLE_BOTTOM_MARGIN_FRACTION, AppSettings.MAX_SUBTITLE_BOTTOM_MARGIN_FRACTION),
    )

    suspend fun setSubtitleStrokeAlpha(alpha: Float) = set(
        Keys.SUBTITLE_STROKE_ALPHA,
        alpha.coerceIn(AppSettings.MIN_SUBTITLE_STROKE_ALPHA, AppSettings.MAX_SUBTITLE_STROKE_ALPHA),
    )

    suspend fun setDefaultResizeMode(mode: String) =
        set(Keys.DEFAULT_RESIZE_MODE, mode.trim().uppercase(Locale.ROOT).ifBlank { AppSettings.DEFAULT_RESIZE_MODE })

    suspend fun setVolumeBoostPercent(percent: Int) = set(
        Keys.VOLUME_BOOST_PERCENT,
        percent.coerceIn(AppSettings.MIN_VOLUME_BOOST_PERCENT, AppSettings.MAX_VOLUME_BOOST_PERCENT),
    )

    suspend fun setReaderPrefetchPages(pages: Int) = set(
        Keys.READER_PREFETCH_PAGES,
        pages.coerceIn(AppSettings.MIN_READER_PREFETCH_PAGES, AppSettings.MAX_READER_PREFETCH_PAGES),
    )

    suspend fun setReaderMemoryBudgetMb(budgetMb: Int) = set(
        Keys.READER_MEMORY_BUDGET_MB,
        budgetMb.coerceIn(AppSettings.MIN_READER_MEMORY_BUDGET_MB, AppSettings.MAX_READER_MEMORY_BUDGET_MB),
    )

    suspend fun setImageLoadConcurrency(threads: Int) = set(
        Keys.IMAGE_LOAD_CONCURRENCY,
        threads.coerceIn(AppSettings.MIN_IMAGE_CONCURRENCY, AppSettings.MAX_IMAGE_CONCURRENCY),
    )

    suspend fun setReaderImageUpscaleScale(factor: Int) =
        set(Keys.READER_IMAGE_UPSCALE_SCALE, ImageUpscaleMode.fromFactor(factor).factor)

    suspend fun setNovelTypography(settings: NovelTypographySettings) =
        set(Keys.NOVEL_TYPOGRAPHY, encodeNovelTypography(settings.sanitized()))

    suspend fun setNovelFontFamily(family: String) =
        set(Keys.NOVEL_FONT_FAMILY, family.trim().uppercase(Locale.ROOT).ifBlank { AppSettings.DEFAULT_NOVEL_FONT_FAMILY })

    suspend fun setNovelPageAnimation(animation: String) =
        set(Keys.NOVEL_PAGE_ANIMATION, animation.trim().uppercase(Locale.ROOT).ifBlank { AppSettings.DEFAULT_NOVEL_PAGE_ANIMATION })

    suspend fun setAudioPlaybackSpeed(speed: Float) = set(
        Keys.AUDIO_PLAYBACK_SPEED,
        speed.coerceIn(AppSettings.MIN_AUDIO_PLAYBACK_SPEED, AppSettings.MAX_AUDIO_PLAYBACK_SPEED),
    )

    suspend fun setAudioSeekStepSeconds(seconds: Int) = set(
        Keys.AUDIO_SEEK_STEP_SECONDS,
        seconds.coerceIn(AppSettings.MIN_AUDIO_SEEK_STEP_SECONDS, AppSettings.MAX_AUDIO_SEEK_STEP_SECONDS),
    )

    suspend fun setAudioEqualizerEnabled(enabled: Boolean) = set(Keys.AUDIO_EQUALIZER_ENABLED, enabled)

    suspend fun setAudioEqualizerBands(bandsJson: String) =
        set(Keys.AUDIO_EQUALIZER_BANDS, bandsJson.trim().takeIf(String::isNotEmpty) ?: "[]")

    suspend fun setSiteHidden(siteId: SiteId, hidden: Boolean) {
        val value = SiteId.of(siteId.value).value
        store.edit { prefs ->
            val current = prefs[Keys.HIDDEN_SITE_IDS].orEmpty()
            prefs[Keys.HIDDEN_SITE_IDS] = if (hidden) current + value else current - value
        }
    }

    /** Make imported site markers durable before Room exposes restored media rows. */
    suspend fun applyBackupHiddenSites(hiddenSites: Set<SiteId>) {
        if (hiddenSites.isEmpty()) return
        store.edit { prefs -> prefs.mergeHiddenSites(hiddenSites) }
    }

    suspend fun setWebDavSyncCompleted(epochMs: Long, state: WebDavAutoSyncState) {
        store.edit { prefs ->
            prefs[Keys.WEBDAV_LAST_SYNC_AT] = epochMs.coerceAtLeast(0L)
            prefs[Keys.WEBDAV_AUTO_SYNC_STATE] = encodeWebDavAutoSyncState(state)
        }
    }

    suspend fun clearWebDavSyncState() {
        store.edit { prefs ->
            prefs.remove(Keys.WEBDAV_LAST_SYNC_AT)
            prefs.remove(Keys.WEBDAV_AUTO_SYNC_STATE)
        }
    }

    suspend fun consumeSiteSwitchTutorial(): Boolean {
        var consumed = false
        store.edit { prefs ->
            if (prefs[Keys.SITE_SWITCH_TUTORIAL_SEEN] != true) {
                prefs[Keys.SITE_SWITCH_TUTORIAL_SEEN] = true
                consumed = true
            }
        }
        return consumed
    }

    suspend fun markTutorialSeen(tutorialId: String) {
        val clean = tutorialId.trim()
        if (clean.isEmpty()) return
        store.edit { prefs ->
            val current = decodeStringSet(prefs[Keys.SEEN_TUTORIALS])
            if (clean !in current) prefs[Keys.SEEN_TUTORIALS] = encodeStringSet(current + clean)
        }
    }

    suspend fun markTutorialsSeen(tutorialIds: Collection<String>) {
        val cleaned = tutorialIds.map(String::trim).filter(String::isNotEmpty)
        if (cleaned.isEmpty()) return
        store.edit { prefs ->
            val current = decodeStringSet(prefs[Keys.SEEN_TUTORIALS])
            prefs[Keys.SEEN_TUTORIALS] = encodeStringSet(current + cleaned)
        }
    }

    suspend fun resetAllTutorials() {
        store.edit { prefs ->
            prefs[Keys.SEEN_TUTORIALS] = ""
            prefs[Keys.SITE_SWITCH_TUTORIAL_SEEN] = false
        }
    }
}

internal fun MutablePreferences.writeSiteLanguage(siteId: SiteId, language: ComicLanguage) {
    val key = Keys.siteLanguage(siteId)
    if (language == ComicLanguage.ALL) remove(key) else this[key] = language.name
}

internal fun MutablePreferences.mergeHiddenSites(hiddenSites: Collection<SiteId>) {
    this[Keys.HIDDEN_SITE_IDS] = this[Keys.HIDDEN_SITE_IDS].orEmpty() + hiddenSites.map { it.value }
}
