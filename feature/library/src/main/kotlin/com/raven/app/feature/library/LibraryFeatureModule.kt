package com.raven.app.feature.library

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.network.NetworkMonitor
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/**
 * Koin DI module for `:feature:library` per `ARCHITECTURE.md` §3.1.
 * Registers [LibraryDownloadGateway] backed by `DownloadCoordinator` plus all Library ViewModels.
 */
val libraryFeatureModule: Module = module {
    viewModel {
        LibrarySearchViewModel(
            searchRepository = get(),
            localLibrary = get(),
            downloads = get(),
            dispatchers = get(),
            privateLibrary = get(),
            siteRegistry = get(),
        )
    }
    single { SeriesCatalogStatus() }

    viewModel {
        SeriesFollowWorkbenchViewModel(
            subscriptions = get(),
            preferences = get(),
            downloads = get(),
            network = get(),
            dispatchers = get(),
            history = get(),
            catalogStatus = get(),
        )
    }

    single<LibraryDownloadGateway> {
        DownloadCoordinatorGateway(
            coordinator = get(),
            offlineCleanup = get(),
            privateLibrary = get(),
            downloadStateRepository = getOrNull(),
            storageRootManager = getOrNull(),
        )
    }

    single {
        SeriesFollowSyncRunner(
            subscriptionRepository = get(),
            siteRegistry = get(),
            dispatchers = get(),
            catalogStatus = get(),
            sessionStore = get(),
            routeEpoch = get<NetworkMonitor>().routeEpoch,
        )
    }

    single {
        SubscriptionSyncRunner(
            subscriptionRepository = get(),
            preferencesRepository = get(),
            siteRegistry = get(),
            dispatchers = get(),
            seriesFollowRunner = get(),
        )
    }

    viewModel {
        ProfileViewModel(
            privateLibrary = get(),
            historyRepository = get(),
            shelfRepository = get(),
            subscriptionRepository = get(),
            favoriteRepository = get(),
            bookmarkRepository = get(),
            localLibraryImporter = get(),
            downloadGateway = get(),
            preferencesRepository = get(),
            siteRegistry = get(),
            dispatchers = get(),
        )
    }

    viewModel {
        StatsViewModel(
            transactionRunner = get(),
            historyRepository = get(),
            favoriteRepository = get(),
            shelfRepository = get(),
            downloadGateway = get(),
            mediaTagCacheRepository = get(),
            siteRegistry = get(),
            readingSessionRepository = getOrNull(),
            tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
            dispatchers = get(),
            privateLibrary = getOrNull(),
        )
    }

    viewModel {
        LibraryHubViewModel(
            dependencies = LibraryHubViewModelDependencies(
                shelfRepository = get(),
                historyRepository = get(),
                favoriteRepository = get(),
                bookmarkRepository = get(),
                subscriptionRepository = get(),
                downloadGateway = get(),
                localLibraryImporter = get(),
                siteRegistry = get(),
                dispatchers = get(),
                preferencesRepository = get(),
                privateLibrary = get(),
            ),
            savedStateHandle = get(),
        )
    }

    viewModel { params ->
        ShelfDetailViewModel(
            target = params.get<ShelfDetailTarget>(),
            shelfRepository = get(),
            historyRepository = get(),
            downloadGateway = get(),
            playbackQueueStore = get(),
            siteRegistry = get(),
            dispatchers = get(),
            privateLibrary = getOrNull(),
        )
    }

    viewModel { params ->
        val routeParams = params.getOrNull<FavoritesParams>()
        FavoritesViewModel(
            favoriteRepository = get(),
            folderRepository = get(),
            authorOverrideRepository = get(),
            tagOverrideRepository = get(),
            mediaTagCacheRepository = get(),
            preferencesRepository = get(),
            shelfRepository = get(),
            siteRegistry = get(),
            dispatchers = get(),
            initialSiteId = routeParams?.initialSiteId,
            privateLibrary = getOrNull(),
        )
    }

    viewModel {
        HistoryViewModel(
            historyRepository = get(),
            shelfRepository = get(),
            siteRegistry = get(),
            dispatchers = get(),
        )
    }

    viewModel {
        ImageFavoritesViewModel(
            bookmarkRepository = get(),
            siteRegistry = get(),
            dispatchers = get(),
            mediaTagCacheRepository = get(),
        )
    }

    viewModel {
        LocalLibraryViewModel(
            privateLibrary = get(),
            localLibraryImporter = get(),
            shelfRepository = get(),
            historyRepository = get(),
            dispatchers = get(),
            favoriteRepository = getOrNull(),
            bookmarkRepository = getOrNull(),
        )
    }

    viewModel { params ->
        val routeParams = params.getOrNull<DownloadsParams>()
        DownloadsViewModel(
            downloadGateway = get(),
            siteRegistry = get(),
            dispatchers = get(),
            mediaTagCacheRepository = get(),
            tagOverrideRepository = get(),
            authorOverrideRepository = get(),
            preferencesRepository = get(),
            offlineUpscale = getOrNull(),
            tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
            initialSiteId = routeParams?.initialSiteId,
        )
    }

    viewModel { params ->
        val routeParams = params.getOrNull<SubscriptionsParams>()
        SubscriptionsViewModel(
            initialSiteId = routeParams?.initialSiteId,
            subscriptionRepository = get(),
            preferencesRepository = get(),
            siteRegistry = get(),
            dispatchers = get(),
            syncRunner = get(),
            privateLibrary = getOrNull(),
        )
    }
}
