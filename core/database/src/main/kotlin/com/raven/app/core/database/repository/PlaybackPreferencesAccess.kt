package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** Room-backed global `"*"` and per-site [PlaybackPreferences] access. */
internal class PlaybackPreferencesAccess(
    private val playbackPreferencesDao: PlaybackPreferencesDao? = null,
    private val settingsFlow: Flow<AppSettings>,
    private val transactionRunner: DatabaseTransactionRunner? = null,
) {
    private fun observe(siteId: String) =
        transactionRunner.read(Select.Playback, siteId, native = { playback(it) }) {
            checkNotNull(playbackPreferencesDao).observeBySite(siteId)
        }

    fun observeGlobalPlaybackPreferences(): Flow<PlaybackPreferences> =
        combine(
            observe(PlaybackPreferencesEntity.GLOBAL_SITE_ID),
            settingsFlow,
            ::resolveGlobalPlaybackPreferences,
        )

    fun observeSitePlaybackPreferences(siteId: SiteId): Flow<PlaybackPreferences?> =
        observe(siteId.value).map { it?.toDomain() }

    /**
     * Resolves effective playback preferences for [siteId]:
     * per-site Room override -> global `"*"` Room row -> [AppSettings] defaults.
     */
    fun observeEffectivePlaybackPreferences(siteId: SiteId): Flow<PlaybackPreferences> =
        transactionRunner.read(
            Select.EffectivePlayback, siteId.value, siteId.value,
            native = { query ->
                combine(playback(query), settingsFlow) { row, settings ->
                    val result = resolveGlobalPlaybackPreferences(row, settings)
                    if (result.siteId == siteId) result else result.copy(siteId = siteId)
                }
            },
        ) {
            combine(
                observeSitePlaybackPreferences(siteId),
                observeGlobalPlaybackPreferences(),
            ) { siteOverride, global ->
                siteOverride ?: global.copy(siteId = siteId)
            }
        }

    suspend fun savePlaybackPreferences(preferences: PlaybackPreferences) {
        val row = preferences.toEntity()
        transactionRunner.write(Change.SavePlayback, *row.arguments()) ?: checkNotNull(playbackPreferencesDao).upsert(row)
    }

    suspend fun resetSitePlaybackPreferences(siteId: SiteId) {
        transactionRunner.write(Change.DeletePlayback, siteId.value) ?: checkNotNull(playbackPreferencesDao).deleteBySite(siteId.value)
    }
}
