package com.raven.app.feature.library

import com.raven.app.core.common.TagDictionary
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/**
 * Koin DI module for `:feature:library` per `ARCHITECTURE.md` §3.1.
 * Registers [LibraryDownloadGateway] backed by `DownloadCoordinator` plus all Library ViewModels.
 */
val libraryFeatureModule: Module = module {
    viewModel { LibrarySearchViewModel(get(), get(), get(), get(), get(), get(), getOrNull(), getOrNull()) }
    viewModel { SeriesFollowWorkbenchViewModel(get(), get(), get(), get(), get()) }

    single<LibraryDownloadGateway> {
        DownloadCoordinatorGateway(
            coordinator = get(),
            privateLibrary = get(),
            downloadStateRepository = getOrNull(),
        )
    }

    single {
        SeriesFollowSyncRunner(
            subscriptionRepository = get(),
            siteRegistry = get(),
            dispatchers = get(),
        )
    }

    single {
        SubscriptionSyncRunner(
            subscriptionRepository = get(),
            blockedTermsRepository = get(),
            preferencesRepository = get(),
            siteRegistry = get(),
            dispatchers = get(),
            tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
            mediaTagCacheRepository = get(),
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
            historyRepository = get(),
            favoriteRepository = get(),
            shelfRepository = get(),
            downloadGateway = get(),
            mediaTagCacheRepository = get(),
            siteRegistry = get(),
            tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
            dispatchers = get(),
            privateLibrary = getOrNull(),
        )
    }

    viewModel {
        LibraryHubViewModel(
            privateLibrary = get(),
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
            preferencesRepository = get(),
            tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
            initialSiteId = routeParams?.initialSiteId,
        )
    }

    viewModel { params ->
        val routeParams = params.getOrNull<SubscriptionsParams>()
        SubscriptionsViewModel(
            initialSiteId = routeParams?.initialSiteId,
            subscriptionRepository = get(),
            blockedTermsRepository = get(),
            preferencesRepository = get(),
            siteRegistry = get(),
            dispatchers = get(),
            tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
            mediaTagCacheRepository = get(),
            syncRunner = get(),
            privateLibrary = getOrNull(),
        )
    }
}
