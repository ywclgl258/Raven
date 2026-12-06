package com.raven.app

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.designsystem.component.RavenAdaptiveScaffold
import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.core.designsystem.state.enumStateSaver
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.SiteRegistry

/**
 * Root Compose shell hosting [RavenAdaptiveScaffold], the complete 31-destination Type-Safe [NavHost],
 * and incoming shared-URL confirmation bottom sheet.
 */
@Composable
fun RavenAppShell(
    siteRegistry: SiteRegistry,
    hostActions: MainActivityHostActions,
    unreadInboxCount: Int,
    pendingNavigationRoute: RavenRoute?,
    onConsumeNavigationRoute: () -> Unit,
    pendingSharedLink: SharedLinkPrompt?,
    onDismissSharedLink: () -> Unit,
    privateLibrary: PrivateLibraryAccess,
    modifier: Modifier = Modifier,
    isIncognito: Boolean = false,
    onExitIncognito: (() -> Unit)? = null,
    safeCoverMode: Boolean = false,
    onToggleSafeCoverMode: (() -> Unit)? = null,
    railExtended: Boolean = false,
    onToggleRailExtended: (() -> Unit)? = null,
    navController: NavHostController = rememberNavController(),
    hostSnackbarState: SnackbarHostState? = null,
) {
    val visibilityState = remember(privateLibrary) { privateLibrary.observe() }
        .collectAsState(initial = privateLibrary.snapshot())
    val visibility by visibilityState
    val lastTopDestinationState = rememberSaveable(saver = enumStateSaver(RavenTopDestination.entries)) {
        mutableStateOf(RavenTopDestination.HOME)
    }
    val reselectBus = remember { TopDestinationReselectBus() }
    val selectTopDestination = rememberSelectTopDestination(
        navController = navController,
        owningTopDestination = { lastTopDestinationState.value },
        reselectBus = reselectBus,
    )
    val openSearchRoute = rememberOpenSearchRoute(navController, selectTopDestination)
    val navigateReaderRoute = rememberNavigateReaderRoute(navController)
    PendingNavigationEffects(
        navController, visibility, navigateReaderRoute, pendingNavigationRoute,
        onConsumeNavigationRoute, pendingSharedLink, onDismissSharedLink,
    )
    // Destinations read these states without replacing the navigation graph builder.
    val latestSafeCoverMode = rememberUpdatedState(safeCoverMode)
    val latestToggleSafeCoverMode = rememberUpdatedState(onToggleSafeCoverMode)
    val browseNavigator = rememberRavenBrowseNavigator(
        navController, hostActions, openSearchRoute, navigateReaderRoute, latestToggleSafeCoverMode,
    )
    val libraryNavigator = rememberRavenLibraryNavigator(navController, hostActions, openSearchRoute, navigateReaderRoute)
    val readerNavigator = remember(navController, siteRegistry, hostActions, navigateReaderRoute, libraryNavigator) {
        RavenReaderNavigator(navController, siteRegistry, hostActions, navigateReaderRoute, libraryNavigator)
    }
    val settingsNavigator = rememberSettingsNavigator(navController, hostActions)

    RavenShellScaffold(
        navController = navController,
        selectTopDestination = selectTopDestination,
        unreadInboxCount = unreadInboxCount,
        isIncognito = isIncognito,
        onExitIncognito = onExitIncognito,
        hostSnackbarState = hostSnackbarState,
        lastTopDestinationState = lastTopDestinationState,
        railExtended = railExtended,
        onToggleRailExtended = onToggleRailExtended,
        modifier = modifier,
    ) { routeKey ->
        RavenRouteHost(navController, routeKey) {
            browseDestinations(
                navController, visibilityState, latestSafeCoverMode, latestToggleSafeCoverMode,
                browseNavigator, libraryNavigator, reselectBus,
            )
            mediaDestinations(navController, visibilityState, hostActions, openSearchRoute, browseNavigator, libraryNavigator, readerNavigator)
            libraryDestinations(navController, visibilityState, libraryNavigator)
            settingsDestinations(navController, visibilityState, settingsNavigator)
        }
    }
    val visibleSharedLink = pendingSharedLink?.takeIf { visibility?.allows(it) == true }
    SharedLinkNavigation(visibleSharedLink, onDismissSharedLink, navController, hostActions, navigateReaderRoute)
}
