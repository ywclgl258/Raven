@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media

import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.download.ActiveReaderSessions
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.download.DownloadEngines
import com.raven.app.core.media.download.DownloadInfrastructure
import com.raven.app.core.media.download.OfflineAutoCleanup
import com.raven.app.core.media.download.DownloadNotificationPrivacy
import com.raven.app.core.media.download.DownloadPolicyController
import com.raven.app.core.media.download.GalleryDownloadEngine
import com.raven.app.core.media.download.GalleryRetryWakeupWorker
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.media.download.VideoDownloadEngine
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.download.file.FileDownloadEngine
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.media.playback.registerPlaybackBindings
import com.raven.app.core.media.reader.GalleryExporter
import com.raven.app.core.media.reader.GalleryPageOptions
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.reader.GalleryUpscaleSupport
import com.raven.app.core.media.reader.JmcomicBitmapUnscrambler
import com.raven.app.core.media.reader.OfflineUpscaleService
import com.raven.app.core.media.reader.SrBitmapCache
import com.raven.app.core.media.reader.UpscaleEngineInstaller
import com.raven.app.core.media.reader.UpscaleModelManager
import com.raven.app.core.media.storage.DuplicateScanner
import com.raven.app.core.media.storage.LocalLibraryCleanup
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.network.HostPacer
import com.raven.app.core.network.NetworkQualifiers
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.flow.first
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.dsl.workerOf
import org.koin.core.module.Module
import org.koin.dsl.module
import com.raven.app.core.media.reader.duplicateBookCandidates

/**
 * Koin DI module for `:core:media` per `ARCHITECTURE.md` §3.1.
 *
 * Uses lazy `{ get<SiteRegistry>() }` and engine getters where needed to guarantee zero circular
 * DI initialization across `:core:network`, `:core:database`, `:core:media`, and `:sites:*`.
 */
val coreMediaModule: Module = module {
    // ---- Storage & Local Library ----
    single {
        StorageRootManager(
            context = androidContext(),
            knownSource = { it.isKnown || get<SiteRegistry>().knownDescriptor(it) != null },
            settingsDataStore = get(),
            privateLibrary = get(),
            dispatchers = get(),
        )
    }

    single {
        LocalLibraryImporter(
            context = androidContext(),
            dispatchers = get(),
            metadataDao = get(),
        )
    }

    single { get<LocalLibraryImporter>().novelStore() }

    single {
        LocalLibraryCleanup(
            localLibraryImporter = get(),
            shelfRepository = get(),
            historyRepository = get(),
            favoriteRepository = get(),
            bookmarkRepository = get(),
            transactionRunner = get(),
            cleanupDao = get(),
        )
    }

    registerPlaybackBindings()

    single {
        DownloadNotificationPrivacy(
            privateLibrary = get(),
            settingsDataStore = get(),
            scope = get(NetworkQualifiers.APPLICATION_SCOPE),
        )
    }

    // ---- Reader & Gallery Core ----
    single { JmcomicBitmapUnscrambler() }

    single {
        UpscaleModelManager(
            context = androidContext(),
            httpClient = get(NetworkQualifiers.IMAGE),
        )
    }

    single {
        UpscaleEngineInstaller(
            context = androidContext(),
            httpClient = get(NetworkQualifiers.IMAGE),
        )
    }

    single { SrBitmapCache(androidContext()) }

    single {
        GalleryPageRepository(
            context = androidContext(),
            imageClient = get<RavenOkHttpPool>().let { it.siteOriginCalls(it.imageClient) },
            storageRootManager = get(),
            localLibraryImporter = get(),
            siteRegistryProvider = { get<SiteRegistry>() },
            unscrambler = get(),
            dispatchers = get(),
            options = GalleryPageOptions(
                hostPacer = get<HostPacer>(),
                errorReporter = getOrNull(),
                isIncognito = { siteId -> get<PreferencesRepository>().privacy.isIncognitoForSite(siteId) },
            ),
            upscale = GalleryUpscaleSupport(
                upscaleModelManager = get(),
                upscaleEngineInstaller = get(),
                srCache = get(),
            ),
        )
    }

    single {
        GalleryExporter(
            context = androidContext(),
            dispatchers = get(),
        )
    }

    single {
        OfflineUpscaleService(
            repository = get(),
            preferencesRepository = get(),
            siteRegistryProvider = { get<SiteRegistry>() },
            scope = get(NetworkQualifiers.APPLICATION_SCOPE),
            dispatchers = get(),
        )
    }

    single {
        DuplicateScanner(
            localImporter = get(),
            downloadedBookProvider = { shouldStop ->
                get<GalleryPageRepository>().duplicateBookCandidates(shouldStop)
            },
            dispatchers = get(),
        )
    }

    // ---- Unified Download & Sequential Queue Core ----
    single {
        VideoDownloadEngine(
            context = androidContext(),
            downloadCaches = get(),
            transportFactory = get(),
            storageRootManager = get(),
            downloadStateRepository = get(),
            siteRegistryProvider = { get<SiteRegistry>() },
            applicationScope = get(NetworkQualifiers.APPLICATION_SCOPE),
            dispatchers = get(),
            notificationPrivacyProvider = get<DownloadNotificationPrivacy>()::isSensitive,
        )
    }

    single {
        GalleryDownloadEngine(
            context = androidContext(),
            galleryPageRepository = get(),
            storageRootManager = get(),
            downloadStateRepository = get(),
            applicationScope = get(NetworkQualifiers.APPLICATION_SCOPE),
            dispatchers = get(),
            networkAllowedProvider = { get<DownloadPolicyController>().isNetworkAllowed },
            preferOriginalProvider = { item ->
                get<PreferencesRepository>()
                    .reader.observeEffectiveReaderPreferences(item.siteId, item.id)
                    .first()
                    .preferOriginalImages
            },
            concurrencyProvider = { siteId ->
                val requested = get<PreferencesRepository>().currentSettings().imageLoadConcurrency
                get<GalleryPageRepository>().recommendedImageConcurrency(siteId, requested)
            },
            notificationPrivacyProvider = get<DownloadNotificationPrivacy>()::isSensitive,
        )
    }

    single {
        DownloadPolicyController(
            networkMonitor = get(),
            settingsDataStore = get(),
            applicationScope = get(NetworkQualifiers.APPLICATION_SCOPE),
            applyVideoRequirements = { req -> get<VideoDownloadEngine>().setRequirements(req) },
            onGalleryPolicyChanged = { allowed ->
                val engine = get<GalleryDownloadEngine>()
                engine.waitForNetwork()
                if (allowed) engine.resumePending()
            },
        )
    }

    single { ActiveReaderSessions() }
    single {
        OfflineAutoCleanup(
            downloadsStore = get(),
            preferences = get(),
            downloads = get(),
            activeMediaKeys = {
                buildSet {
                    addAll(get<ActiveReaderSessions>().keys())
                    val video = get<PlayerSessionController>().state.value
                    if (video.isInitialized && video.siteId != null && !video.mediaId.isNullOrBlank()) {
                        add("${video.siteId.value}:${video.mediaId}")
                    }
                    val audio = get<AudioPlaybackController>().state.value
                    if (audio != null) {
                        add("${audio.siteId.value}:${audio.mediaId}")
                    }
                }
            },
            readingStore = get(),
            retentionStore = get(),
        )
    }

    single {
        FileDownloadEngine(
            networkAllowed = { get<DownloadPolicyController>().isNetworkAllowed },
            scheduleRetry = { id, wait ->
                com.raven.app.core.media.download.GalleryRetryWakeupWorker.schedule(androidContext(), id, wait, file = true)
            },
            storage = get(),
            repository = get(),
            scope = get(NetworkQualifiers.APPLICATION_SCOPE),
            sources = listOf(
                com.raven.app.core.media.download.file.AudioFileDownloadSource(get()),
                com.raven.app.core.media.download.file.NovelFileDownloadSource(get()),
            ),
        )
    }
    single {
        DownloadCoordinator(
            engines = DownloadEngines(
                video = get(),
                gallery = get(),
                file = get(),
            ),
            downloadPolicyController = get(),
            downloadStateRepository = get(),
            infrastructure = DownloadInfrastructure(
                storageRootManager = get(),
                downloadCaches = get(),
                galleryPageRepository = get(),
                localLibraryImporter = get(),
                settingsDataStore = get(),
            ),
            siteRegistryProvider = { get<SiteRegistry>() },
            applicationScope = get(NetworkQualifiers.APPLICATION_SCOPE),
            dispatchers = get(),
        )
    }

    single {
        PlaybackQueueStore(
            context = androidContext(),
            dispatchers = get(),
            applicationScope = get(NetworkQualifiers.APPLICATION_SCOPE),
        )
    }

    workerOf(::GalleryRetryWakeupWorker)
}
