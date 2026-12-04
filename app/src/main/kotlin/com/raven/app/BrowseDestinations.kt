package com.raven.app

import androidx.compose.runtime.State
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.browse.BrowseNavigator
import com.raven.app.feature.browse.ExploreScreen
import com.raven.app.feature.browse.HomeScreen
import com.raven.app.feature.browse.SearchScreen
import com.raven.app.feature.browse.SiteDirectoryScreen
import com.raven.app.feature.browse.SiteFeedScreen
import com.raven.app.feature.browse.SiteFunctionsScreen
import com.raven.app.feature.library.LibraryHubScreen
import com.raven.app.feature.library.LibraryNavigator
import com.raven.app.feature.library.ProfileScreen

internal fun NavGraphBuilder.browseDestinations(
    navController: NavHostController,
    visibilityState: State<PrivateLibraryVisibility?>,
    safeCoverMode: State<Boolean>,
    onToggleSafeCoverMode: State<(() -> Unit)?>,
    browseNavigator: BrowseNavigator,
    libraryNavigator: LibraryNavigator,
) {
    composable<RavenRoute.Home> {
        HomeScreen(
            navigator = browseNavigator,
            modifier = rememberBrowseViewport(navController),
            safeCoverMode = safeCoverMode.value,
            onToggleSafeCoverMode = onToggleSafeCoverMode.value,
        )
    }
    composable<RavenRoute.Explore> {
        ExploreScreen(
            navigator = browseNavigator,
            modifier = rememberBrowseViewport(navController),
            safeCoverMode = safeCoverMode.value,
            onToggleSafeCoverMode = onToggleSafeCoverMode.value,
        )
    }
    privateDestination<RavenRoute.Search>(navController, visibilityState) { route ->
        SearchScreen(
            navigator = browseNavigator,
            modifier = rememberBrowseViewport(navController),
            route = route,
            safeCoverMode = safeCoverMode.value,
            onToggleSafeCoverMode = onToggleSafeCoverMode.value,
        )
    }
    privateDestination<RavenRoute.Library>(navController, visibilityState) { route ->
        LibraryHubScreen(
            navigator = libraryNavigator,
            initialTab = route.initialTab,
            siteId = route.siteId?.takeIf(String::isNotBlank)?.let(SiteId::of),
        )
    }
    composable<RavenRoute.Profile> {
        ProfileScreen(navigator = libraryNavigator)
    }

    // ---- Browse Sub-Routes ----
    privateDestination<RavenRoute.SiteFeed>(navController, visibilityState) { route ->
        SiteFeedScreen(route = route, navigator = browseNavigator)
    }
    privateDestination<RavenRoute.SiteDirectory>(navController, visibilityState) { route ->
        SiteDirectoryScreen(route = route, navigator = browseNavigator)
    }
    privateDestination<RavenRoute.SiteFunctions>(navController, visibilityState) { route ->
        SiteFunctionsScreen(route = route, navigator = browseNavigator)
    }
}
