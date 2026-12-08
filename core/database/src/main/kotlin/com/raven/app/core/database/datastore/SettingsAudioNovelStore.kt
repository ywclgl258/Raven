package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences

/**
 * v18 global audio + novel display writes. [SettingsDataStore] delegates this interface, so
 * callers keep using `settingsDataStore.setNovelFontFamily(...)` unchanged.
 */
interface AudioNovelSettings {
    suspend fun setNovelFontFamily(family: String)
    suspend fun setNovelPageAnimation(animation: String)
    suspend fun setAudioPlaybackSpeed(speed: Float)
    suspend fun setAudioSeekStepSeconds(seconds: Int)
    suspend fun setAudioEqualizerEnabled(enabled: Boolean)
    suspend fun setAudioEqualizerBands(bandsJson: String)
}

internal class AudioNovelSettingsStore(dataStore: DataStore<Preferences>) : AudioNovelSettings {
    private val writes = SettingsWrites(dataStore)

    override suspend fun setNovelFontFamily(family: String) = writes.setNovelFontFamily(family)
    override suspend fun setNovelPageAnimation(animation: String) = writes.setNovelPageAnimation(animation)
    override suspend fun setAudioPlaybackSpeed(speed: Float) = writes.setAudioPlaybackSpeed(speed)
    override suspend fun setAudioSeekStepSeconds(seconds: Int) = writes.setAudioSeekStepSeconds(seconds)
    override suspend fun setAudioEqualizerEnabled(enabled: Boolean) = writes.setAudioEqualizerEnabled(enabled)
    override suspend fun setAudioEqualizerBands(bandsJson: String) = writes.setAudioEqualizerBands(bandsJson)
}
