package com.raven.app.core.database.repository

import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.PlayerGestureLimits

internal fun resolveGlobalPlaybackPreferences(row: PlaybackPreferencesEntity?, settings: AppSettings): PlaybackPreferences =
    row?.toDomain() ?: PlaybackPreferences(
        siteId = null,
        defaultSpeed = settings.defaultPlaybackSpeed,
        preferredQuality = settings.preferredQuality,
        autoFullscreen = settings.autoFullscreen,
        gestureSensitivitySeconds = PlayerGestureLimits.DEFAULT,
    )
