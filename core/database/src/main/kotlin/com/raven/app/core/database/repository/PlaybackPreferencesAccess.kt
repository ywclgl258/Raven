package com.raven.app.core.database.repository

import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** Room-backed global `"*"` and per-site [PlaybackPreferences] access. */
internal class PlaybackPreferencesAccess(
    private val playbackPreferencesDao: PlaybackPreferencesDao,
    private val settingsFlow: Flow<AppSettings>,
) {
    fun observeGlobalPlaybackPreferences(): Flow<PlaybackPreferences> =
        combine(
            playbackPreferencesDao.observeBySite(PlaybackPreferencesEntity.GLOBAL_SITE_ID),
            settingsFlow,
            ::resolveGlobalPlaybackPreferences,
        )

    fun observeSitePlaybackPreferences(siteId: SiteId): Flow<PlaybackPreferences?> =
        playbackPreferencesDao.observeBySite(siteId.value).map { it?.toDomain() }

    /**
     * Resolves effective playback preferences for [siteId]:
     * per-site Room override -> global `"*"` Room row -> [AppSettings] defaults.
     */
    fun observeEffectivePlaybackPreferences(siteId: SiteId): Flow<PlaybackPreferences> =
        combine(
            observeSitePlaybackPreferences(siteId),
            observeGlobalPlaybackPreferences(),
        ) { siteOverride, global ->
            siteOverride ?: global.copy(siteId = siteId)
        }

    suspend fun savePlaybackPreferences(preferences: PlaybackPreferences) {
        playbackPreferencesDao.upsert(preferences.toEntity())
    }

    suspend fun resetSitePlaybackPreferences(siteId: SiteId) {
        playbackPreferencesDao.deleteBySite(siteId.value)
    }
}
