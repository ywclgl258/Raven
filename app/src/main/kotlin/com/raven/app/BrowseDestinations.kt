package com.raven.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.designsystem.component.LocalTopDestinationReselectEvents
import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.browse.BrowseNavigator
import com.raven.app.feature.browse.ExploreScreen
import com.raven.app.feature.browse.HomeScreen
import com.raven.app.feature.browse.HomeViewModel
import com.raven.app.feature.browse.SearchScreen
import com.raven.app.feature.browse.SiteDirectoryScreen
import com.raven.app.feature.browse.SiteFeedScreen
import com.raven.app.feature.browse.SiteFunctionsScreen
import com.raven.app.feature.library.LibraryHubScreen
import com.raven.app.feature.library.LibraryNavigator
import com.raven.app.feature.library.ProfileScreen
import org.koin.androidx.compose.koinViewModel

@Composable
private fun TopDestinationReselectBus.ProvideReselectEvents(
    destination: RavenTopDestination?,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalTopDestinationReselectEvents provides destination?.let(::eventsFor), content = content)
}

internal fun NavGraphBuilder.browseDestinations(
    navController: NavHostController,
    visibilityState: State<PrivateLibraryVisibility?>,
    safeCoverMode: State<Boolean>,
    onToggleSafeCoverMode: State<(() -> Unit)?>,
    browseNavigator: BrowseNavigator,
    libraryNavigator: LibraryNavigator,
    reselectBus: TopDestinationReselectBus,
) {
    composable<RavenRoute.Home> {
        reselectBus.ProvideReselectEvents(RavenTopDestination.HOME) {
            HomeScreen(
                navigator = browseNavigator,
                modifier = Modifier.rememberBrowseViewport(navController),
                safeCoverMode = safeCoverMode.value,
                onToggleSafeCoverMode = onToggleSafeCoverMode.value,
            )
        }
    }
    composable<RavenRoute.Explore> {
        reselectBus.ProvideReselectEvents(RavenTopDestination.EXPLORE) {
            ExploreScreen(
                navigator = browseNavigator,
                modifier = Modifier.rememberBrowseViewport(navController),
                safeCoverMode = safeCoverMode.value,
                onToggleSafeCoverMode = onToggleSafeCoverMode.value,
            )
        }
    }
    privateDestination<RavenRoute.Search>(navController, visibilityState) { route ->
        val destination = resolveTopLevelDestination(route)
        val home = navController.previousBackStackEntry?.takeIf {
            !route.crossSite && route.initialMediaKind != null && it.destination.hasRoute<RavenRoute.Home>()
        }
        reselectBus.ProvideReselectEvents(destination) {
            SearchScreen(
                homeSearch = home?.let { koinViewModel<HomeViewModel>(viewModelStoreOwner = it).homeSearchContext(route) },
                navigator = browseNavigator,
                modifier = Modifier.rememberBrowseViewport(navController),
                route = route,
                onNavigateBack = if (destination == null) browseNavigator::navigateBack else null,
                safeCoverMode = safeCoverMode.value,
                onToggleSafeCoverMode = onToggleSafeCoverMode.value,
            )
        }
    }
    privateDestination<RavenRoute.Library>(navController, visibilityState) {
        reselectBus.ProvideReselectEvents(RavenTopDestination.LIBRARY) {
            LibraryHubScreen(
                navigator = libraryNavigator,
                modifier = Modifier.rememberBrowseViewport(navController),
            )
        }
    }
    composable<RavenRoute.Profile> {
        reselectBus.ProvideReselectEvents(RavenTopDestination.PROFILE) {
            ProfileScreen(navigator = libraryNavigator)
        }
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
