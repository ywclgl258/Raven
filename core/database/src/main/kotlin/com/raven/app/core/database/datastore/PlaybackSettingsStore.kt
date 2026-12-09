package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.model.AppSettings
import java.util.Locale

/** Playback behaviour: quality, speed, caching, subtitles and the global audio settings. */
class PlaybackSettingsStore internal constructor(private val store: DataStore<Preferences>) {

    suspend fun setAutoFullscreen(enabled: Boolean) = store.setPreference(Keys.AUTO_FULLSCREEN, enabled)

    suspend fun setPreferredQuality(quality: String) = store.setPreference(
        Keys.PREFERRED_QUALITY,
        quality.trim().ifBlank { AppSettings.DEFAULT_PREFERRED_QUALITY },
    )

    suspend fun setDefaultPlaybackSpeed(speed: Float) = store.setPreference(
        Keys.DEFAULT_PLAYBACK_SPEED,
        speed.coerceIn(AppSettings.MIN_PLAYBACK_SPEED, AppSettings.MAX_PLAYBACK_SPEED),
    )

    suspend fun setStreamCacheEnabled(enabled: Boolean) = store.setPreference(Keys.STREAM_CACHE_ENABLED, enabled)

    suspend fun setSeekCacheEnabled(enabled: Boolean) = store.setPreference(Keys.SEEK_CACHE_ENABLED, enabled)

    suspend fun setAutoplayVideo(enabled: Boolean) = store.setPreference(Keys.AUTOPLAY_VIDEO, enabled)

    suspend fun setAutoContinueQueue(enabled: Boolean) = store.setPreference(Keys.AUTO_CONTINUE_QUEUE, enabled)

    suspend fun setBackgroundAudioPlayback(enabled: Boolean) =
        store.setPreference(Keys.BACKGROUND_AUDIO_PLAYBACK, enabled)

    suspend fun setAutoPipEnabled(enabled: Boolean) = store.setPreference(Keys.AUTO_PIP_ENABLED, enabled)

    suspend fun setDefaultResizeMode(mode: String) = store.setPreference(
        Keys.DEFAULT_RESIZE_MODE,
        mode.trim().uppercase(Locale.ROOT).ifBlank { AppSettings.DEFAULT_RESIZE_MODE },
    )

    suspend fun setVolumeBoostPercent(percent: Int) = store.setPreference(
        Keys.VOLUME_BOOST_PERCENT,
        percent.coerceIn(AppSettings.MIN_VOLUME_BOOST_PERCENT, AppSettings.MAX_VOLUME_BOOST_PERCENT),
    )

    suspend fun setSubtitleFontScale(scale: Float) = store.setPreference(
        Keys.SUBTITLE_FONT_SCALE,
        scale.coerceIn(AppSettings.MIN_SUBTITLE_FONT_SCALE, AppSettings.MAX_SUBTITLE_FONT_SCALE),
    )

    suspend fun setSubtitleBottomMarginFraction(fraction: Float) = store.setPreference(
        Keys.SUBTITLE_BOTTOM_MARGIN_FRACTION,
        fraction.coerceIn(
            AppSettings.MIN_SUBTITLE_BOTTOM_MARGIN_FRACTION,
            AppSettings.MAX_SUBTITLE_BOTTOM_MARGIN_FRACTION,
        ),
    )

    suspend fun setSubtitleStrokeAlpha(alpha: Float) = store.setPreference(
        Keys.SUBTITLE_STROKE_ALPHA,
        alpha.coerceIn(AppSettings.MIN_SUBTITLE_STROKE_ALPHA, AppSettings.MAX_SUBTITLE_STROKE_ALPHA),
    )

    suspend fun setAudioPlaybackSpeed(speed: Float) = store.setPreference(
        Keys.AUDIO_PLAYBACK_SPEED,
        speed.coerceIn(AppSettings.MIN_AUDIO_PLAYBACK_SPEED, AppSettings.MAX_AUDIO_PLAYBACK_SPEED),
    )

    suspend fun setAudioSeekStepSeconds(seconds: Int) = store.setPreference(
        Keys.AUDIO_SEEK_STEP_SECONDS,
        seconds.coerceIn(AppSettings.MIN_AUDIO_SEEK_STEP_SECONDS, AppSettings.MAX_AUDIO_SEEK_STEP_SECONDS),
    )

    suspend fun setAudioEqualizerEnabled(enabled: Boolean) = store.setPreference(Keys.AUDIO_EQUALIZER_ENABLED, enabled)

    suspend fun setAudioEqualizerBands(bandsJson: String) = store.setPreference(
        Keys.AUDIO_EQUALIZER_BANDS,
        bandsJson.trim().takeIf(String::isNotEmpty) ?: "[]",
    )
}
