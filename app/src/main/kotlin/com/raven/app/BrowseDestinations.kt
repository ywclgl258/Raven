package com.raven.app

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.runtime.CompositionLocalProvider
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

@OptIn(ExperimentalSharedTransitionApi::class)
internal fun NavGraphBuilder.browseDestinations(
    navController: NavHostController,
    visibilityState: State<PrivateLibraryVisibility?>,
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: (() -> Unit)?,
    browseNavigator: BrowseNavigator,
    libraryNavigator: LibraryNavigator,
) {
    composable<RavenRoute.Home> {
        CompositionLocalProvider(LocalRavenAnimatedVisibilityScope provides this) {
            HomeScreen(
                navigator = browseNavigator,
                safeCoverMode = safeCoverMode,
                onToggleSafeCoverMode = onToggleSafeCoverMode,
            )
        }
    }
    composable<RavenRoute.Explore> {
        CompositionLocalProvider(LocalRavenAnimatedVisibilityScope provides this) {
            ExploreScreen(
                navigator = browseNavigator,
                safeCoverMode = safeCoverMode,
                onToggleSafeCoverMode = onToggleSafeCoverMode,
            )
        }
    }
    privateDestination<RavenRoute.Search>(navController, visibilityState) { route ->
        CompositionLocalProvider(LocalRavenAnimatedVisibilityScope provides this) {
            SearchScreen(
                navigator = browseNavigator,
                route = route,
                safeCoverMode = safeCoverMode,
                onToggleSafeCoverMode = onToggleSafeCoverMode,
            )
        }
    }
    privateDestination<RavenRoute.Library>(navController, visibilityState) { route ->
        CompositionLocalProvider(LocalRavenAnimatedVisibilityScope provides this) {
            LibraryHubScreen(
                navigator = libraryNavigator,
                initialTab = route.initialTab,
                siteId = route.siteId?.takeIf(String::isNotBlank)?.let(SiteId::of),
            )
        }
    }
    composable<RavenRoute.Profile> {
        ProfileScreen(navigator = libraryNavigator)
    }

    // ---- Browse Sub-Routes ----
    privateDestination<RavenRoute.SiteFeed>(navController, visibilityState) { route ->
        WithRavenAnimatedVisibilityScope {
            SiteFeedScreen(route = route, navigator = browseNavigator)
        }
    }
    privateDestination<RavenRoute.SiteDirectory>(navController, visibilityState) { route ->
        WithRavenAnimatedVisibilityScope {
            SiteDirectoryScreen(route = route, navigator = browseNavigator)
        }
    }
    privateDestination<RavenRoute.SiteFunctions>(navController, visibilityState) { route ->
        WithRavenAnimatedVisibilityScope {
            SiteFunctionsScreen(route = route, navigator = browseNavigator)
        }
    }
}
