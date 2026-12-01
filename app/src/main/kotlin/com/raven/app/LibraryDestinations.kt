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

internal fun NavGraphBuilder.libraryDestinations(
    navController: NavHostController,
    visibilityState: State<PrivateLibraryVisibility?>,
    libraryNavigator: LibraryNavigator,
) {
    privateDestination<RavenRoute.Downloads>(navController, visibilityState) { route ->
        LibraryHubScreen(
            navigator = libraryNavigator,
            initialTab = if (route.initialTab.equals("favorites", ignoreCase = true)) "favorites" else "downloads",
            siteId = route.siteId?.takeIf(String::isNotBlank)?.let(SiteId::of),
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
        )
    }
    composable<RavenRoute.Stats> {
        StatsScreen(navigator = libraryNavigator)
    }
    composable<RavenRoute.History> {
        HistoryScreen(navigator = libraryNavigator)
    }
    composable<RavenRoute.ImageFavorites> {
        LibraryHubScreen(navigator = libraryNavigator, initialTab = "images")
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
        LibraryHubScreen(navigator = libraryNavigator, initialTab = "local")
    }
}
