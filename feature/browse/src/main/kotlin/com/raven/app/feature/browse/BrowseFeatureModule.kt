package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.network.SiteConnectionWarmer
import java.io.File
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/**
 * Koin DI module for `:feature:browse` per `ARCHITECTURE.md` §3.1.
 * Registers [HomeViewModel], [ExploreViewModel], [ExploreRecommendationsViewModel],
 * [SiteFeedViewModel], [SiteDirectoryViewModel], [SiteFunctionsViewModel], and [SearchViewModel].
 */
val browseFeatureModule: Module = module {
    single { ExploreTastePreferences(androidContext()) }
    single { DiscoveryHomeFeed() }
    single { HomeFeedSnapshotStore(File(androidContext().cacheDir, "home-feed-snapshots")) }
    single { FeedPageSnapshotStore(File(androidContext().cacheDir, "feed-page-snapshots")) }
    single { SiteFeedPageCache() }

    viewModel {
        ExploreRecommendationsViewModel(
            likeRepository = get(),
            preferencesRepository = get(),
            mediaTagCacheRepository = get(),
            feedEventRepository = get(),
            siteRegistry = get(),
            dispatchers = get(),
            tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
            tastePreferences = get(),
            privateLibrary = getOrNull(),
        )
    }

    viewModel {
        HomeViewModel(
            siteRegistry = get(),
            preferencesRepository = get(),
            historyRepository = get(),
            favoriteRepository = get(),
            shelfRepository = get(),
            browsePositionRepository = get(),
            dispatchers = get(),
            dependencies = HomeViewModelDependencies(
                subscriptions = get(),
                tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
                tagDictionaryRepository = get(),
                downloadStateRepository = get(),
            downloadEnqueuer = CoordinatorBrowseDownloadEnqueuer(coordinator = get<com.raven.app.core.media.download.DownloadCoordinator>()),
                privateLibrary = getOrNull(),
                sessionStore = get(),
                discoveryHome = get(),
                routeEpoch = getOrNull<NetworkMonitor>()?.routeEpoch,
                networkConnected = getOrNull<NetworkMonitor>()?.isConnected,
                snapshotStore = get(),
                connectionWarmer = getOrNull<SiteConnectionWarmer>(),
            )
        )
    }

    viewModel {
        ExploreViewModel(
            siteRegistry = get(),
            preferencesRepository = get(),
            historyRepository = get(),
            shelfRepository = get(),
            dispatchers = get(),
            dependencies = ExploreViewModelDependencies(
                tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
                tagDictionaryRepository = get(),
                favoriteRepository = get(),
                downloadStateRepository = get(),
            downloadEnqueuer = CoordinatorBrowseDownloadEnqueuer(coordinator = get<com.raven.app.core.media.download.DownloadCoordinator>()),
                privateLibrary = getOrNull(),
                sessionStore = get(),
                discoveryHome = get(),
                routeEpoch = getOrNull<NetworkMonitor>()?.routeEpoch,
                connectionWarmer = getOrNull<SiteConnectionWarmer>(),
                snapshotStore = get(),
            )
        )
    }

    viewModel { params ->
        SiteFeedViewModel(
            route = params.get<RavenRoute.SiteFeed>(),
            siteRegistry = get(),
            preferencesRepository = get(),
            historyRepository = get(),
            shelfRepository = get(),
            subscriptionRepository = get(),
            dispatchers = get(),
            dependencies = SiteFeedViewModelDependencies(
                tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
                tagDictionaryRepository = get(),
                favoriteRepository = get(),
                downloadStateRepository = get(),
            downloadEnqueuer = CoordinatorBrowseDownloadEnqueuer(coordinator = get<com.raven.app.core.media.download.DownloadCoordinator>()),
                sessionStore = get(),
                pageCache = get(),
                snapshotStore = get(),
                privateLibrary = getOrNull(),
            )
        )
    }

    viewModel { params ->
        SiteDirectoryViewModel(
            route = params.get<RavenRoute.SiteDirectory>(),
            siteRegistry = get(),
            preferencesRepository = get(),
            dispatchers = get(),
            tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
            sessionStore = get(),
        )
    }

    viewModel { params ->
        SiteFunctionsViewModel(
            route = params.get<RavenRoute.SiteFunctions>(),
            siteRegistry = get(),
            preferencesRepository = get(),
            favoriteRepository = get(),
            downloadStateRepository = get(),
            subscriptionRepository = get(),
            dispatchers = get(),
        )
    }

    viewModel { params ->
        SearchViewModel(
            initialRoute = params.getOrNull<RavenRoute.Search>() ?: RavenRoute.Search(),
            homeSearch = params.getOrNull<HomeSearchContext>(),
            dependencies = SearchViewModelDependencies(
                siteRegistry = get(),
                preferencesRepository = get(),
                searchHistoryRepository = get(),
                subscriptionRepository = get(),
                historyRepository = get(),
                shelfRepository = get(),
                dispatchers = get(),
                tagDictionary = getOrNull<TagDictionary>() ?: TagDictionary.default,
                mediaTagCacheRepository = get(),
                mediaAuthorOverrideRepository = get(),
                tagDictionaryRepository = get(),
                favoriteRepository = get(),
                downloadStateRepository = get(),
            downloadEnqueuer = CoordinatorBrowseDownloadEnqueuer(coordinator = get<com.raven.app.core.media.download.DownloadCoordinator>()),
                privateLibrary = getOrNull(),
                sessionStore = get(),
                routeEpoch = getOrNull<NetworkMonitor>()?.routeEpoch,
                networkConnected = getOrNull<NetworkMonitor>()?.isConnected,
            )
        )
    }
}
