package com.raven.app.feature.reader

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.network.NetworkQualifiers
import com.raven.app.feature.reader.novel.EdgeTtsClient
import com.raven.app.feature.reader.novel.NovelApiTtsPlayer
import com.raven.app.feature.reader.novel.NovelApiTtsSynthesizer
import java.net.ProxySelector
import com.raven.app.feature.reader.novel.NovelChapterCache
import com.raven.app.feature.reader.novel.NovelDetailCachePolicy
import com.raven.app.feature.reader.novel.NovelDetailViewModel
import com.raven.app.feature.reader.novel.NovelReaderViewModel
import com.raven.app.core.network.RavenHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/**
 * Koin DI module for `:feature:reader` per `ARCHITECTURE.md` §3.1.
 * Registers [GalleryDetailViewModel] and [ReaderViewModel].
 */
val readerFeatureModule: Module = module {
    single { ReaderChapterHandoff() }
    single {
        val storage = get<com.raven.app.core.media.storage.StorageRootManager>()
        NovelChapterCache(androidContext(), extraRoots = { storage.readableLayouts().map { it.novelDir } })
    }
    single {
        EdgeTtsClient(
            apiClient = get<RavenHttpClient>(NetworkQualifiers.API),
            proxySelector = getOrNull<ProxySelector>(),
        )
    }
    single {
        NovelApiTtsSynthesizer(
            apiClient = get<RavenHttpClient>(NetworkQualifiers.API),
            edgeTtsClient = get(),
        )
    }
    single {
        NovelApiTtsPlayer(
            synthesizer = get(),
            cacheDir = androidContext().cacheDir.resolve("novel_tts").also { it.mkdirs() },
            sourceStore = get(),
        )
    }

    viewModel { params ->
        GalleryDetailViewModel(
            route = params.get<RavenRoute.GalleryDetail>(),
            dependencies = GalleryDetailRepositoryDependencies(
                siteRegistry = get(),
                galleryPageRepository = get(),
                localLibraryImporter = get(),
                downloadCoordinator = get(),
                galleryExporter = get(),
                historyRepository = get(),
                favoriteRepository = get(),
                shelfRepository = get(),
                bookmarkRepository = get(),
                subscriptionRepository = get(),
                preferencesRepository = get(),
                dispatchers = get(),
            ),
            options = GalleryDetailViewModelOptions(
                tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
                mediaTagCacheRepository = get(),
                tagDictionaryRepository = get(),
                likeRepository = get(),
                persistenceScope = get(NetworkQualifiers.APPLICATION_SCOPE),
            ),
        )
    }

    viewModel { params ->
        ReaderViewModel(
            route = params.get<RavenRoute.Reader>(),
            dependencies = ReaderRepositoryViewModelDependencies(
                siteRegistry = get(),
                galleryPageRepository = get(),
                galleryExporter = get(),
                historyRepository = get(),
                bookmarkRepository = get(),
                preferencesRepository = get(),
                shelfRepository = get(),
                playbackQueueStore = get(),
                dispatchers = get(),
            ),
            bindings = ReaderRepositoryViewModelBindings(
                applicationScope = get(NetworkQualifiers.APPLICATION_SCOPE),
                subscriptionRepository = get(),
                handoff = get(),
                recommendedOffscreenBudgetBytes = ReaderBuffer.recommendedOffscreenBudgetBytes(androidContext()),
                downloadGateway = CoordinatorGalleryDownloadGateway(get()),
                readingSessionRepository = getOrNull(),
                activeReaderSessions = get(),
            ),
        )
    }

    viewModel { params ->
        NovelDetailViewModel(
            route = params.get<RavenRoute.NovelDetail>(),
            siteRegistry = get(),
            favoriteRepository = get(),
            historyRepository = get(),
            novelChapterCache = get(),
            dispatchers = get(),
            downloadCoordinator = getOrNull(),
            localLibraryImporter = getOrNull(),
            localNovelStore = getOrNull(),
            cachePolicy = NovelDetailCachePolicy(
                preferencesRepository = getOrNull(),
                sessionStore = getOrNull(),
                privateLibrary = getOrNull(),
            ),
        )
    }

    viewModel { params ->
        NovelReaderViewModel(
            route = params.get<RavenRoute.NovelReader>(),
            siteRegistry = get(),
            historyRepository = get(),
            preferencesRepository = get(),
            novelChapterCache = get(),
            dispatchers = get(),
            novelPreferences = getOrNull(),
            annotationRepository = getOrNull(),
            sessionRepository = getOrNull(),
            localLibraryImporter = getOrNull(),
            localNovelStore = getOrNull(),
        )
    }
}
