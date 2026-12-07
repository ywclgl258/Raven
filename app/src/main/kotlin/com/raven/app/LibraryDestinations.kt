package com.raven.app

import androidx.compose.runtime.State
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.library.HistoryScreen
import com.raven.app.feature.library.LibraryHubScreen
import com.raven.app.feature.library.LibraryNavigator
import com.raven.app.feature.library.ShelfDetailScreen
import com.raven.app.feature.library.SmartShelfDetailScreen
import com.raven.app.feature.library.StatsScreen
import com.raven.app.feature.library.SubscriptionsUpdatesPane
import com.raven.app.feature.library.SubscriptionsUpdatesScreen

internal fun librarySubpageTitleForInitialTab(initialTab: String?): String = when (initialTab?.lowercase()) {
    "downloads" -> "离线下载"
    "favorites" -> "全部收藏"
    "local" -> "本地导入"
    "images" -> "单图收藏"
    "shelves" -> "片单"
    else -> "收藏"
}

internal fun NavGraphBuilder.libraryDestinations(
    navController: NavHostController,
    visibilityState: State<PrivateLibraryVisibility?>,
    libraryNavigator: LibraryNavigator,
) {
    privateDestination<RavenRoute.Downloads>(navController, visibilityState) { route ->
        val tab = if (route.initialTab.equals("favorites", ignoreCase = true)) "favorites" else "downloads"
        LibraryHubScreen(
            navigator = libraryNavigator,
            initialTab = tab,
            siteId = route.siteId?.takeIf(String::isNotBlank)?.let(SiteId::of),
            showBackButton = true,
            onBack = libraryNavigator::navigateBack,
            title = librarySubpageTitleForInitialTab(tab),
        )
    }
    privateDestination<RavenRoute.ShelfDetail>(navController, visibilityState) { route ->
        ShelfDetailScreen(shelfId = route.shelfId, navigator = libraryNavigator)
    }
    composable<RavenRoute.SmartShelfDetail> { backStackEntry ->
        val route = backStackEntry.toRoute<RavenRoute.SmartShelfDetail>()
        SmartShelfDetailScreen(smartShelfId = route.smartShelfId, navigator = libraryNavigator)
    }
    privateDestination<RavenRoute.Favorites>(navController, visibilityState) { route ->
        LibraryHubScreen(
            navigator = libraryNavigator,
            initialTab = "favorites",
            siteId = route.siteId?.takeIf(String::isNotBlank)?.let(SiteId::of),
            showBackButton = true,
            onBack = libraryNavigator::navigateBack,
            title = "全部收藏",
        )
    }
    composable<RavenRoute.Stats> {
        StatsScreen(navigator = libraryNavigator)
    }
    composable<RavenRoute.History> {
        HistoryScreen(navigator = libraryNavigator)
    }
    composable<RavenRoute.ImageFavorites> {
        LibraryHubScreen(
            navigator = libraryNavigator,
            initialTab = "images",
            showBackButton = true,
            onBack = libraryNavigator::navigateBack,
            title = "单图收藏",
        )
    }
    privateDestination<RavenRoute.Subscriptions>(navController, visibilityState) { route ->
        val initialSiteId = route.siteId?.takeIf { it.isNotBlank() }?.let(SiteId::of)
        SubscriptionsUpdatesScreen(
            navigator = libraryNavigator,
            initialPane = SubscriptionsUpdatesPane.SUBSCRIPTIONS,
            initialSiteId = initialSiteId,
        )
    }
    composable<RavenRoute.GlobalInbox> {
        SubscriptionsUpdatesScreen(navigator = libraryNavigator)
    }
    composable<RavenRoute.LocalLibrary> {
        LibraryHubScreen(
            navigator = libraryNavigator,
            initialTab = "local",
            showBackButton = true,
            onBack = libraryNavigator::navigateBack,
            title = "本地导入",
        )
    }
}
