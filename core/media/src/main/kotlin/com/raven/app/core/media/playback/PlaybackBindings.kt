@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.cast.LanCastManager
import com.raven.app.core.network.NetworkQualifiers
import com.raven.app.core.sitespi.SiteRegistry
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module

internal fun Module.registerPlaybackBindings() {
    single {
        LinkSpeedEstimator(
            context = androidContext(),
            networkMonitor = get(),
        )
    }

    single {
        MediaBandwidthProber(
            mediaClient = get(NetworkQualifiers.MEDIA),
            siteRegistryProvider = { get<SiteRegistry>() },
            dispatchers = get(),
        )
    }

    single {
        MediaTransportDataSourceFactory(
            mediaClient = get(NetworkQualifiers.MEDIA),
            siteRegistryProvider = { get<SiteRegistry>() },
        )
    }

    single {
        DownloadCaches(
            context = androidContext(),
            storageRootManager = get(),
            transportFactory = get(),
            applicationScope = get(NetworkQualifiers.APPLICATION_SCOPE),
            dispatchers = get(),
        )
    }

    single {
        PlayerSessionController(
            context = androidContext(),
            downloadCaches = get(),
            linkSpeedEstimator = get(),
            transportFactory = get(),
            seekPreviewHttp = get(),
            dispatchers = get(),
            isIncognito = { siteId -> get<PreferencesRepository>().privacy.isIncognitoForSite(siteId) },
        )
    }

    single {
        RavenMediaBitmapLoader(
            imageClient = get(NetworkQualifiers.IMAGE),
            siteRegistryProvider = { get<SiteRegistry>() },
            dispatchers = get(),
        )
    }

    single {
        AudioPlaybackController(
            context = androidContext(),
            transportFactory = get(),
            settingsDataStore = get(),
            history = get(),
            dispatchers = get(),
            privateLibrary = get(),
            onStartingPlayback = { get<PlayerSessionController>().stopForAudio() },
            artworkBitmapLoader = get<RavenMediaBitmapLoader>(),
        )
    }

    single {
        LanCastManager(
            context = androidContext(),
            dispatchers = get(),
            downloadCaches = get(),
            transportFactory = get(),
        )
    }
}
