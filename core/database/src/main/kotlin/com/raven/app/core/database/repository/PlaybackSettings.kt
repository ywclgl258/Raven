package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow

/** Playback behaviour: quality, speed, caching, subtitles, audio and per-site playback overrides. */
class PlaybackSettings internal constructor(
    private val settingsDataStore: SettingsDataStore,
    playbackPreferencesDao: PlaybackPreferencesDao? = null,
    transactionRunner: DatabaseTransactionRunner? = null,
) {

    private val playbackAccess = PlaybackPreferencesAccess(playbackPreferencesDao, settingsDataStore.settings, transactionRunner)

    suspend fun setAutoFullscreen(enabled: Boolean) = settingsDataStore.playback.setAutoFullscreen(enabled)

    suspend fun setPreferredQuality(quality: String) = settingsDataStore.playback.setPreferredQuality(quality)

    suspend fun setDefaultPlaybackSpeed(speed: Float) = settingsDataStore.playback.setDefaultPlaybackSpeed(speed)

    suspend fun setStreamCacheEnabled(enabled: Boolean) = settingsDataStore.playback.setStreamCacheEnabled(enabled)

    suspend fun setSeekCacheEnabled(enabled: Boolean) = settingsDataStore.playback.setSeekCacheEnabled(enabled)

    suspend fun setSubtitleFontScale(scale: Float) = settingsDataStore.playback.setSubtitleFontScale(scale)

    suspend fun setSubtitleBottomMarginFraction(fraction: Float) =
        settingsDataStore.playback.setSubtitleBottomMarginFraction(fraction)

    suspend fun setSubtitleStrokeAlpha(alpha: Float) = settingsDataStore.playback.setSubtitleStrokeAlpha(alpha)

    suspend fun setDefaultResizeMode(mode: String) = settingsDataStore.playback.setDefaultResizeMode(mode)

    suspend fun setVolumeBoostPercent(percent: Int) = settingsDataStore.playback.setVolumeBoostPercent(percent)

    suspend fun setAutoplayVideo(enabled: Boolean) = settingsDataStore.playback.setAutoplayVideo(enabled)

    suspend fun setAutoContinueQueue(enabled: Boolean) = settingsDataStore.playback.setAutoContinueQueue(enabled)

    suspend fun setBackgroundAudioPlayback(enabled: Boolean) = settingsDataStore.playback.setBackgroundAudioPlayback(enabled)

    suspend fun setAutoPipEnabled(enabled: Boolean) = settingsDataStore.playback.setAutoPipEnabled(enabled)

    suspend fun setAudioPlaybackSpeed(speed: Float) = settingsDataStore.playback.setAudioPlaybackSpeed(speed)

    suspend fun setAudioSeekStepSeconds(seconds: Int) = settingsDataStore.playback.setAudioSeekStepSeconds(seconds)

    suspend fun setAudioEqualizerEnabled(enabled: Boolean) = settingsDataStore.playback.setAudioEqualizerEnabled(enabled)

    suspend fun setAudioEqualizerBands(bandsJson: String) = settingsDataStore.playback.setAudioEqualizerBands(bandsJson)

    // ---- Room PlaybackPreferences (global "*" + per-site override) ----

    fun observeGlobalPlaybackPreferences(): Flow<PlaybackPreferences> = playbackAccess.observeGlobalPlaybackPreferences()

    fun observeSitePlaybackPreferences(siteId: SiteId): Flow<PlaybackPreferences?> = playbackAccess.observeSitePlaybackPreferences(siteId)

    fun observeEffectivePlaybackPreferences(siteId: SiteId): Flow<PlaybackPreferences> = playbackAccess.observeEffectivePlaybackPreferences(siteId)

    suspend fun savePlaybackPreferences(preferences: PlaybackPreferences) = playbackAccess.savePlaybackPreferences(preferences)

    suspend fun resetSitePlaybackPreferences(siteId: SiteId) = playbackAccess.resetSitePlaybackPreferences(siteId)

    // ---- Room ReaderPreferences (global "*" -> per-site "" -> per-book mediaId) ----
}
