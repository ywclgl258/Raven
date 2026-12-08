package com.raven.app.core.database.datastore

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.model.AppSettings
import java.util.Locale

/**
 * v18 global audio + novel display settings. Split out of [SettingsPortableBackup] to keep that
 * file under the 250-line ceiling; the key set is merged into `PORTABLE_BACKUP_KEYS`.
 */
internal object SettingsAudioNovelBackup {
    val keys: Set<String> = setOf(
        Keys.KEY_NOVEL_FONT_FAMILY,
        Keys.KEY_NOVEL_PAGE_ANIMATION,
        Keys.KEY_AUDIO_PLAYBACK_SPEED,
        Keys.KEY_AUDIO_SEEK_STEP_SECONDS,
        Keys.KEY_AUDIO_EQUALIZER_ENABLED,
        Keys.KEY_AUDIO_EQUALIZER_BANDS,
    )

    fun encode(settings: AppSettings): Map<String, String> = mapOf(
        Keys.KEY_NOVEL_FONT_FAMILY to settings.novelFontFamily,
        Keys.KEY_NOVEL_PAGE_ANIMATION to settings.novelPageAnimation,
        Keys.KEY_AUDIO_PLAYBACK_SPEED to settings.audioPlaybackSpeed.toString(),
        Keys.KEY_AUDIO_SEEK_STEP_SECONDS to settings.audioSeekStepSeconds.toString(),
        Keys.KEY_AUDIO_EQUALIZER_ENABLED to settings.audioEqualizerEnabled.toString(),
        Keys.KEY_AUDIO_EQUALIZER_BANDS to settings.audioEqualizerBands,
    )

    fun apply(
        prefs: MutablePreferences,
        settingsMap: Map<String, String>,
        restoreFloat: (Preferences.Key<Float>, (String) -> Float?) -> Unit,
        restoreInt: (Preferences.Key<Int>, (String) -> Int?) -> Unit,
        restoreString: (Preferences.Key<String>, (String) -> String?) -> Unit,
        restoreBoolean: (Preferences.Key<Boolean>) -> Unit,
    ) {
        restoreString(Keys.NOVEL_FONT_FAMILY) { it.trim().takeIf(String::isNotEmpty)?.uppercase(Locale.ROOT) }
        restoreString(Keys.NOVEL_PAGE_ANIMATION) { it.trim().takeIf(String::isNotEmpty)?.uppercase(Locale.ROOT) }
        restoreFloat(Keys.AUDIO_PLAYBACK_SPEED) {
            it.toFloatOrNull()?.coerceIn(AppSettings.MIN_AUDIO_PLAYBACK_SPEED, AppSettings.MAX_AUDIO_PLAYBACK_SPEED)
        }
        restoreInt(Keys.AUDIO_SEEK_STEP_SECONDS) {
            it.toIntOrNull()?.coerceIn(AppSettings.MIN_AUDIO_SEEK_STEP_SECONDS, AppSettings.MAX_AUDIO_SEEK_STEP_SECONDS)
        }
        restoreBoolean(Keys.AUDIO_EQUALIZER_ENABLED)
        restoreString(Keys.AUDIO_EQUALIZER_BANDS) { it.trim().takeIf(String::isNotEmpty) }
    }
}
