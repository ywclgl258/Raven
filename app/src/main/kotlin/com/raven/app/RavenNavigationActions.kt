package com.raven.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.toRoute
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.core.model.RavenRoute
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

internal fun isPureTopLevelSearch(route: RavenRoute.Search): Boolean =
    route.initialQuery.isNullOrBlank() &&
        !route.crossSite &&
        route.sourceSiteId.isNullOrBlank() &&
        route.initialMediaKind.isNullOrBlank() &&
        route.savedSearchId.isNullOrBlank()

internal fun isPureTopLevelLibrary(route: RavenRoute.Library): Boolean =
    route.siteId.isNullOrBlank() && route.initialTab.isNullOrBlank()

/**
 * Pure route-level classification shared between compact bottom-bar visibility and transition
 * selection. Parameterized Search/Library pushes and library sub-routes remain associated with
 * the previous top-level entry in the wide shell.
 */
internal fun resolveTopLevelDestination(route: RavenRoute): RavenTopDestination? = when (route) {
    RavenRoute.Home -> RavenTopDestination.HOME
    RavenRoute.Explore -> RavenTopDestination.EXPLORE
    is RavenRoute.Search -> if (isPureTopLevelSearch(route)) RavenTopDestination.SEARCH else null
    is RavenRoute.Library -> if (isPureTopLevelLibrary(route)) RavenTopDestination.LIBRARY else null
    RavenRoute.Profile -> RavenTopDestination.PROFILE
    else -> null
}

internal fun topLevelTabIndexForRoute(route: RavenRoute): Int? = resolveTopLevelDestination(route)?.ordinal

internal fun NavBackStackEntry.resolveTopLevelDestination(): RavenTopDestination? = when {
    destination.hasRoute<RavenRoute.Home>() -> RavenTopDestination.HOME
    destination.hasRoute<RavenRoute.Explore>() -> RavenTopDestination.EXPLORE
    destination.hasRoute<RavenRoute.Search>() -> {
        val route = runCatching { toRoute<RavenRoute.Search>() }.getOrElse { RavenRoute.Search() }
        resolveTopLevelDestination(route)
    }
    destination.hasRoute<RavenRoute.Library>() -> {
        val route = runCatching { toRoute<RavenRoute.Library>() }.getOrElse { RavenRoute.Library() }
        resolveTopLevelDestination(route)
    }
    destination.hasRoute<RavenRoute.Profile>() -> RavenTopDestination.PROFILE
    else -> null
}

internal enum class TopDestinationAction {
    RESELECT_ROOT,
    POP_TO_ROOT,
    SWITCH_TAB,
}

internal fun planTopDestinationSelection(
    target: RavenTopDestination,
    activeTopDestination: RavenTopDestination?,
    owningTopDestination: RavenTopDestination,
): TopDestinationAction = when {
    activeTopDestination == target -> TopDestinationAction.RESELECT_ROOT
    activeTopDestination == null && owningTopDestination == target -> TopDestinationAction.POP_TO_ROOT
    else -> TopDestinationAction.SWITCH_TAB
}

@Stable
internal class TopDestinationReselectBus {
    private val channels = RavenTopDestination.entries.associateWith {
        MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    }

    fun eventsFor(destination: RavenTopDestination): SharedFlow<Unit> =
        channels.getValue(destination)

    fun emit(destination: RavenTopDestination) {
        channels.getValue(destination).tryEmit(Unit)
    }
}

@Composable
internal fun rememberSelectTopDestination(
    navController: NavHostController,
    owningTopDestination: () -> RavenTopDestination = { RavenTopDestination.HOME },
    reselectBus: TopDestinationReselectBus? = null,
): (RavenTopDestination) -> Unit {
    val latestOwning by rememberUpdatedState(owningTopDestination)
    return remember(navController, reselectBus) {
        select@{ destination ->
            val activeTop = navController.currentBackStackEntry?.resolveTopLevelDestination()
            when (planTopDestinationSelection(destination, activeTop, latestOwning())) {
                TopDestinationAction.RESELECT_ROOT -> {
                    reselectBus?.emit(destination)
                    return@select
                }
                TopDestinationAction.POP_TO_ROOT -> {
                    if (navController.popBackStack(destination.route, inclusive = false)) {
                        return@select
                    }
                }
                TopDestinationAction.SWITCH_TAB -> Unit
            }
            navController.navigate(destination.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }
}

@Composable
internal fun rememberOpenSearchRoute(
    navController: NavHostController,
    selectTopDestination: (RavenTopDestination) -> Unit,
): (RavenRoute.Search) -> Unit {
    return remember(navController, selectTopDestination) {
        { route ->
            openSearchRoute(route, selectTopDestination) { target ->
                navController.navigate(target) { launchSingleTop = true }
            }
        }
    }
}

internal fun openSearchRoute(
    route: RavenRoute.Search,
    selectTopDestination: (RavenTopDestination) -> Unit,
    navigate: (RavenRoute.Search) -> Unit,
) {
    if (isPureTopLevelSearch(route)) selectTopDestination(RavenTopDestination.SEARCH)
    else navigate(route)
}

@Composable
internal fun rememberNavigateReaderRoute(
    navController: NavHostController,
): (RavenRoute.Reader) -> Unit {
    return remember(navController) {
        { readerRoute ->
            val currentEntry = navController.currentBackStackEntry
            val previousEntry = navController.previousBackStackEntry
            val currentReader = currentEntry
                ?.takeIf { it.destination.hasRoute<RavenRoute.Reader>() }
                ?.let { entry -> runCatching { entry.toRoute<RavenRoute.Reader>() }.getOrNull() }
            val currentDetail = currentEntry
                ?.takeIf { it.destination.hasRoute<RavenRoute.GalleryDetail>() }
                ?.let { entry -> runCatching { entry.toRoute<RavenRoute.GalleryDetail>() }.getOrNull() }
            val previousDetail = previousEntry
                ?.takeIf { it.destination.hasRoute<RavenRoute.GalleryDetail>() }
                ?.let { entry -> runCatching { entry.toRoute<RavenRoute.GalleryDetail>() }.getOrNull() }
            val plan = planReaderNavigation(
                currentReader = currentReader,
                currentDetail = currentDetail,
                previousDetail = previousDetail,
                targetReader = readerRoute,
            )
            if (plan.popCurrentReader) {
                navController.popBackStack<RavenRoute.Reader>(inclusive = true)
            }
            if (plan.popStaleParentDetail) {
                navController.popBackStack<RavenRoute.GalleryDetail>(inclusive = true)
            }
            plan.insertParentDetail?.let { parent ->
                navController.navigate(parent) {
                    launchSingleTop = true
                }
            }
            navController.navigate(readerRoute) {
                launchSingleTop = true
            }
        }
    }
}

@Composable
internal fun PendingNavigationEffects(
    navController: NavHostController,
    visibility: PrivateLibraryVisibility?,
    navigateReaderRoute: (RavenRoute.Reader) -> Unit,
    pendingNavigationRoute: RavenRoute?,
    onConsumeNavigationRoute: () -> Unit,
    pendingSharedLink: SharedLinkPrompt?,
    onDismissSharedLink: () -> Unit,
) {
    val latestNavigateReaderRoute by rememberUpdatedState(navigateReaderRoute)
    val latestConsumeNavigationRoute by rememberUpdatedState(onConsumeNavigationRoute)
    val latestDismissSharedLink by rememberUpdatedState(onDismissSharedLink)

    LaunchedEffect(navController, pendingNavigationRoute, visibility) {
        val target = pendingNavigationRoute ?: return@LaunchedEffect
        val policy = visibility ?: return@LaunchedEffect
        if (policy.restoring) return@LaunchedEffect
        if (!policy.allows(target)) {
            latestConsumeNavigationRoute()
            return@LaunchedEffect
        }
        when (target) {
            is RavenRoute.Reader -> latestNavigateReaderRoute(target)
            is RavenRoute.VideoLookup -> {
                navController.navigate(target.detail)
                navController.navigate(target.results)
            }
            else -> navController.navigate(target) { launchSingleTop = true }
        }
        latestConsumeNavigationRoute()
    }

    LaunchedEffect(pendingSharedLink, visibility) {
        val shared = pendingSharedLink ?: return@LaunchedEffect
        val policy = visibility ?: return@LaunchedEffect
        if (!policy.restoring && !policy.allows(shared)) {
            latestDismissSharedLink()
        }
    }
}
