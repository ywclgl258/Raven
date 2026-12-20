package com.raven.app.feature.player

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.playback.AudioSubtitleLoader
import com.raven.app.core.network.NetworkQualifiers
import com.raven.app.core.network.RavenOkHttpPool
import java.io.File
import kotlinx.coroutines.CoroutineScope
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/**
 * Koin DI module for `:feature:player` per `ARCHITECTURE.md` §3.1.
 *
 * Registers [PlayerPlaybackPort], [PlayerOfflinePort], and [PlayerViewModel] (accepting an
 * optional [PlayerLaunchArgs] parameter via `parametersOf(args)` or later via `viewModel.open(args)`).
 * The player session state and its extracted collaborators are composed per ViewModel so each
 * player instance owns isolated mutable state.
 */
val playerFeatureModule: Module = module {
    single { AudioSubtitleLoader(get(), get()) }
    single { DlsiteDetailClient(get<RavenOkHttpPool>().externalApiClient) }
    single { WorkDetailCache(File(androidContext().cacheDir, "work-detail-snapshots")) }
    factory<PlayerPlaybackPort> { Media3PlayerPlaybackPort(controller = get()) }
    factory<PlayerOfflinePort> {
        CoordinatorPlayerOfflinePort(
            downloadCoordinator = get(),
            localLibraryImporter = get(),
        )
    }
    viewModel { params ->
        val session = PlayerSessionState(
            dispatchers = get(),
            siteSessions = get(),
            applicationScope = getOrNull<CoroutineScope>(NetworkQualifiers.APPLICATION_SCOPE),
        )
        val playback = get<PlayerPlaybackPort>()
        val offline = get<PlayerOfflinePort>()
        val preferences = get<PreferencesRepository>()
        val library = PlayerLibraryCoordinator(
            session = session,
            offline = offline,
            playback = playback,
            favorites = get(),
            shelves = get(),
            bookmarks = get(),
            likes = get(),
            subscriptions = get(),
            mediaTagCache = get(),
            tagDictionaryRepository = get(),
            tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
            preferences = preferences,
        )
        val progress = PlayerProgressPolicy(
            session = session,
            playback = playback,
            historyRepository = get(),
            preferencesRepository = preferences,
        )
        PlayerViewModel(
            initialArgs = params.getOrNull<PlayerLaunchArgs>(),
            playback = playback,
            playbackQueueStore = get(),
            mediaLoader = PlayerMediaLoader(
                session = session,
                siteRegistry = get(),
                playback = playback,
                offline = offline,
                preferencesRepository = preferences,
                progress = progress,
                library = library,
                detailCache = getOrNull(),
                privateLibrary = getOrNull(),
            ),
            library = library,
            progressPolicy = progress,
            preferencesRepository = preferences,
            session = session,
            lanCastManager = getOrNull(),
            privateLibrary = get(),
            seriesSkipRuleRepository = getOrNull(),
        )
    }
    viewModel { params ->
        val coordinator = getOrNull<com.raven.app.core.media.download.DownloadCoordinator>()
        AudioWorkViewModel(
            route = params.get(),
            siteRegistry = get(),
            playbackPort = ControllerAudioWorkPlaybackPort(get()),
            queueStore = get(),
            dispatchers = get(),
            repositories = AudioWorkRepositories(
                favoriteRepository = getOrNull(),
                shelfRepository = getOrNull(),
                historyRepository = getOrNull(),
                privateLibrary = getOrNull(),
                mediaTagCacheRepository = getOrNull(),
                preferencesRepository = getOrNull(),
                sessionStore = getOrNull(),
                detailCache = getOrNull(),
            ),
            downloadCoordinatorProvider = coordinator?.let { { it } },
        )
    }
}
