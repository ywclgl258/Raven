package com.raven.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.toRoute
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId

@Composable
internal fun rememberSelectTopDestination(
    navController: NavHostController,
): (RavenTopDestination) -> Unit {
    return remember(navController) {
        { destination ->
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
): (String?, Boolean, SiteId?) -> Unit {
    return remember(navController, selectTopDestination) {
        { initialQuery, crossSite, sourceSiteId ->
            if (initialQuery.isNullOrBlank() && !crossSite) {
                selectTopDestination(RavenTopDestination.SEARCH)
            } else {
                navController.navigate(
                    RavenRoute.Search(
                        initialQuery = initialQuery,
                        crossSite = crossSite,
                        sourceSiteId = sourceSiteId?.value,
                    ),
                ) {
                    launchSingleTop = true
                }
            }
        }
    }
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
    LaunchedEffect(pendingNavigationRoute, visibility) {
        val target = pendingNavigationRoute ?: return@LaunchedEffect
        val policy = visibility ?: return@LaunchedEffect
        if (policy.restoring) return@LaunchedEffect
        if (!policy.allows(target)) {
            onConsumeNavigationRoute()
            return@LaunchedEffect
        }
        if (target is RavenRoute.Reader) {
            navigateReaderRoute(target)
        } else {
            navController.navigate(target) {
                launchSingleTop = true
            }
        }
        onConsumeNavigationRoute()
    }

    LaunchedEffect(pendingSharedLink, visibility) {
        val shared = pendingSharedLink ?: return@LaunchedEffect
        val policy = visibility ?: return@LaunchedEffect
        if (!policy.restoring && !policy.allows(shared)) {
            onDismissSharedLink()
        }
    }
}
