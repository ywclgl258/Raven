package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.model.AppSettings
import kotlinx.coroutines.flow.Flow

/**
 * Unified preferences facade combining [SettingsDataStore] with Room per-site
 * [com.raven.app.core.model.PlaybackPreferences] and per-site/per-book
 * [com.raven.app.core.model.ReaderPreferences].
 *
 * Writes are grouped by capability so callers depend only on the surface they need:
 * [sites], [playback], [reader], [privacy], [appearance], [downloads], [sync]
 * and [tutorials].
 */
class PreferencesRepository(
    private val settingsDataStore: SettingsDataStore,
    playbackPreferencesDao: PlaybackPreferencesDao? = null,
    readerPreferencesDao: ReaderPreferencesDao? = null,
    transactionRunner: DatabaseTransactionRunner? = null,
) {
    val settings: Flow<AppSettings> = settingsDataStore.settings

    val discovery get() = settingsDataStore.discovery

    suspend fun currentSettings(): AppSettings = settingsDataStore.currentSettings()

    val sites = settingsDataStore.sites

    val playback = PlaybackSettings(settingsDataStore, playbackPreferencesDao, transactionRunner)

    val reader = ReaderSettings(settingsDataStore, readerPreferencesDao, transactionRunner)

    val privacy = settingsDataStore.privacy

    val appearance = settingsDataStore.appearance

    val downloads = settingsDataStore.downloads

    val sync = settingsDataStore.sync

    val tutorials = settingsDataStore.tutorials
}
