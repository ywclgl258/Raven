package com.raven.app

import android.net.Uri
import android.os.Bundle
import kotlin.reflect.typeOf
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.designsystem.component.RavenAdaptiveScaffold
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.common.crossSiteWorkQuery
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.browse.BrowseNavigator
import com.raven.app.feature.browse.ExploreScreen
import com.raven.app.feature.browse.HomeScreen
import com.raven.app.feature.browse.SearchScreen
import com.raven.app.feature.browse.SiteDirectoryScreen
import com.raven.app.feature.browse.SiteFeedScreen
import com.raven.app.feature.browse.SiteFunctionsScreen
import com.raven.app.feature.library.HistoryScreen
import com.raven.app.feature.library.LibraryHubScreen
import com.raven.app.feature.library.LibraryNavigator
import com.raven.app.feature.library.ProfileScreen
import com.raven.app.feature.library.ShelfDetailScreen
import com.raven.app.feature.library.SmartShelfDetailScreen
import com.raven.app.feature.library.StatsScreen
import com.raven.app.feature.library.SubscriptionsUpdatesPane
import com.raven.app.feature.library.SubscriptionsUpdatesScreen
import com.raven.app.feature.player.AudioWorkScreen
import com.raven.app.feature.player.AudioWorkViewModel
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.reader.GalleryDetailScreen
import com.raven.app.feature.reader.GalleryDetailViewModel
import com.raven.app.feature.reader.ReaderNavigator
import com.raven.app.feature.reader.ReaderScreen
import com.raven.app.feature.reader.ReaderViewModel
import com.raven.app.feature.settings.BackupRestoreScreen
import com.raven.app.feature.settings.FeedbackScreen
import com.raven.app.feature.settings.BlockedTermsScreen
import com.raven.app.feature.settings.DuplicateScannerScreen
import com.raven.app.feature.settings.SettingsScreen
import com.raven.app.feature.settings.SiteAccountScreen
import com.raven.app.feature.settings.StorageHealthScreen
import com.raven.app.feature.settings.StorageMigrationScreen
import com.raven.app.feature.settings.TagDictionaryScreen
import com.raven.app.feature.settings.lansync.LanSyncScreen
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Root Compose shell hosting [RavenAdaptiveScaffold], the complete 28-destination Type-Safe [NavHost],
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
    modifier: Modifier = Modifier,
    isIncognito: Boolean = false,
    navController: NavHostController = rememberNavController(),
    privateLibrary: PrivateLibraryAccess,
) {
    val visibility by remember(privateLibrary) { privateLibrary.observe() }.collectAsState(initial = null)
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    val activeTopDestination: RavenTopDestination? = when {
        currentDestination == null -> RavenTopDestination.HOME
        currentDestination.hasRoute<RavenRoute.Home>() -> RavenTopDestination.HOME
        currentDestination.hasRoute<RavenRoute.Explore>() -> RavenTopDestination.EXPLORE
        currentDestination.hasRoute<RavenRoute.Search>() -> RavenTopDestination.SEARCH
        currentDestination.hasRoute<RavenRoute.Library>() ||
            currentDestination.hasRoute<RavenRoute.Downloads>() ||
            currentDestination.hasRoute<RavenRoute.Favorites>() ||
            currentDestination.hasRoute<RavenRoute.LocalLibrary>() ||
            currentDestination.hasRoute<RavenRoute.ImageFavorites>() -> RavenTopDestination.LIBRARY
        currentDestination.hasRoute<RavenRoute.Profile>() -> RavenTopDestination.PROFILE
        else -> null
    }

    var lastTopDestination by rememberSaveable { mutableStateOf(RavenTopDestination.HOME) }
    LaunchedEffect(activeTopDestination) {
        if (activeTopDestination != null) {
            lastTopDestination = activeTopDestination
        }
    }

    val selectTopDestination: (RavenTopDestination) -> Unit = remember(navController) {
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

    val openSearchRoute: (String?, Boolean, SiteId?) -> Unit = remember(navController, selectTopDestination) {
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

    val navigateReaderRoute: (RavenRoute.Reader) -> Unit = remember(navController) {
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

    // Consume incoming return-from-PlayerActivity or deep route intents cleanly after unlock.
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

    val browseNavigator = rememberRavenBrowseNavigator(navController, hostActions, openSearchRoute, navigateReaderRoute)

    val libraryNavigator = rememberRavenLibraryNavigator(navController, hostActions, openSearchRoute, navigateReaderRoute)

    val readerNavigator = remember(navController, siteRegistry, hostActions, navigateReaderRoute) {
        object : ReaderNavigator {
            override val fileProviderAuthority: String
                get() = hostActions.fileProviderAuthority

            override fun openReader(
                siteId: SiteId,
                mediaId: String,
                url: String,
                startPage: Int,
                offlineOnly: Boolean,
                queueToken: String?,
                parent: RavenRoute.ReaderParent?,
            ) {
                navigateReaderRoute(
                    RavenRoute.Reader(
                        siteId = siteId.value,
                        mediaId = mediaId,
                        url = url,
                        startPage = startPage.coerceAtLeast(1),
                        offlineOnly = offlineOnly,
                        queueToken = queueToken,
                        parent = parent,
                    ),
                )
            }

            override fun openVideo(
                siteId: SiteId,
                mediaId: String,
                url: String,
                title: String,
                coverUrl: String,
            ) {
                hostActions.launchPlayer(
                    PlayerLaunchArgs(
                        siteId = siteId,
                        mediaId = mediaId,
                        url = url,
                        title = title,
                        coverUrl = coverUrl,
                    ),
                )
            }

            override fun openAudioWork(
                siteId: SiteId,
                mediaId: String,
                url: String,
                title: String,
                coverUrl: String,
            ) {
                navController.navigate(
                    RavenRoute.AudioWork(
                        siteId = siteId.value,
                        mediaId = mediaId,
                        url = url,
                        title = title,
                        coverUrl = coverUrl,
                    ),
                ) {
                    launchSingleTop = true
                }
            }

            // Mixed gallery→video queue: preserve the offline flag and queue token so the player
            // does not re-query online metadata and can continue along the same queue.
            override fun openQueueVideo(
                siteId: SiteId,
                mediaId: String,
                url: String,
                title: String,
                coverUrl: String,
                offlineOnly: Boolean,
                queueToken: String,
            ) {
                hostActions.launchPlayer(
                    PlayerLaunchArgs(
                        siteId = siteId,
                        mediaId = mediaId,
                        url = url,
                        title = title,
                        coverUrl = coverUrl,
                        offlineOnly = offlineOnly,
                        queueToken = queueToken,
                    ),
                )
            }

            override fun openGallery(
                siteId: SiteId,
                mediaId: String,
                url: String,
                offlineOnly: Boolean,
                queueToken: String?,
                parent: RavenRoute.ReaderParent?,
            ) {
                if (!queueToken.isNullOrBlank()) {
                    navigateReaderRoute(
                        RavenRoute.Reader(
                            siteId = siteId.value,
                            mediaId = mediaId,
                            url = url,
                            startPage = 1,
                            offlineOnly = offlineOnly,
                            queueToken = queueToken,
                            parent = parent,
                        ),
                    )
                } else {
                    navController.navigate(
                        RavenRoute.GalleryDetail(siteId = siteId.value, mediaId = mediaId, url = url, parent = parent),
                    )
                }
            }

            override fun openTagFeed(siteId: SiteId, tag: TagRef) {
                navController.navigate(
                    MainActivityIntentContract.resolveTagRoute(siteRegistry, siteId, tag),
                )
            }

            override fun openAuthorFeed(siteId: SiteId, author: AuthorRef) {
                navController.navigate(
                    MainActivityIntentContract.resolveAuthorFeedRoute(siteRegistry, siteId, author),
                )
            }

            override fun openTagSearch(tag: TagRef, crossSite: Boolean, sourceSiteId: SiteId?) {
                navController.navigate(tagSearchRoute(tag, crossSite, sourceSiteId)) {
                    launchSingleTop = true
                }
            }

            override fun openWorkSearch(item: MediaItem) {
                val query = crossSiteWorkQuery(item.title).ifBlank { item.author?.name.orEmpty() }
                if (query.isBlank()) return
                navController.navigate(
                    RavenRoute.Search(
                        initialQuery = query,
                        crossSite = true,
                        sourceSiteId = item.siteId.value,
                        initialMediaKind = item.kind.name,
                    ),
                ) { launchSingleTop = true }
            }

            override fun openAuthorSearch(author: AuthorRef, crossSite: Boolean, sourceSiteId: SiteId?) {
                navController.navigate(authorSearchRoute(author, crossSite, sourceSiteId)) {
                    launchSingleTop = true
                }
            }
            override fun openSiteAccount(siteId: SiteId) {
                navController.navigate(RavenRoute.SiteAccount(siteId = siteId.value)) {
                    launchSingleTop = true
                }
            }

            override fun setSystemBarsVisible(visible: Boolean) {
                hostActions.setSystemBarsVisible(visible)
            }

            override fun setReaderBrightness(value: Float) {
                hostActions.setReaderBrightness(value)
            }

            override fun setKeepScreenOn(enabled: Boolean) {
                hostActions.setKeepScreenOn(enabled)
            }

            override fun shareFiles(uris: List<Uri>, mimeType: String, subject: String) {
                hostActions.shareFiles(uris, mimeType, subject)
            }

            override fun navigateBack() {
                navController.popBackStack()
            }
        }
    }

    val settingsNavigator = rememberSettingsNavigator(navController, hostActions)

    val badges = remember(unreadInboxCount) {
        if (unreadInboxCount > 0) mapOf(RavenTopDestination.PROFILE to unreadInboxCount) else emptyMap()
    }
    val motionReduced = LocalMotionReduced.current

    RavenAdaptiveScaffold(
        currentDestination = activeTopDestination ?: lastTopDestination,
        onDestinationSelected = selectTopDestination,
        showNavigation = activeTopDestination != null,
        badges = badges,
        isIncognito = isIncognito,
        // 音声后台播放时的底部迷你控制栏；音声详情页自身隐藏（详情页已有完整控制台）。
        bottomOverlay = { applyNavigationBarsPadding ->
            AudioMiniBar(
                visible = currentDestination?.hasRoute<RavenRoute.AudioWork>() != true,
                applyNavigationBarsPadding = applyNavigationBarsPadding,
                onOpen = { route ->
                    navController.navigate(route) { launchSingleTop = true }
                },
            )
        },
        modifier = modifier.fillMaxSize(),
    ) {
        NavHost(
            navController = navController,
            startDestination = RavenRoute.Home,
            enterTransition = {
                val fromIdx = initialState.destination.topLevelTabIndex()
                val toIdx = targetState.destination.topLevelTabIndex()
                when {
                    motionReduced -> EnterTransition.None
                    fromIdx != null && toIdx != null -> {
                        ravenTabEnterTransition(RavenMotion.computeTabSlideDirection(fromIdx, toIdx))
                    }
                    targetState.destination.isTopLevelTabDestination() -> ravenTabEnterTransition(direction = 0)
                    initialState.destination.hasRoute<RavenRoute.GalleryDetail>() &&
                        targetState.destination.hasRoute<RavenRoute.Reader>() -> ravenGalleryToReaderEnterTransition()
                    targetState.destination.isImmersiveModalDestination() -> ravenModalEnterTransition()
                    else -> ravenPushEnterTransition()
                }
            },
            exitTransition = {
                val fromIdx = initialState.destination.topLevelTabIndex()
                val toIdx = targetState.destination.topLevelTabIndex()
                when {
                    motionReduced -> ExitTransition.None
                    fromIdx != null && toIdx != null -> {
                        ravenTabExitTransition(RavenMotion.computeTabSlideDirection(fromIdx, toIdx))
                    }
                    targetState.destination.isTopLevelTabDestination() -> ravenTabExitTransition(direction = 0)
                    initialState.destination.hasRoute<RavenRoute.GalleryDetail>() &&
                        targetState.destination.hasRoute<RavenRoute.Reader>() -> ravenModalParentExitTransition()
                    targetState.destination.isImmersiveModalDestination() -> ravenModalParentExitTransition()
                    else -> ravenPushParentExitTransition()
                }
            },
            popEnterTransition = {
                val fromIdx = initialState.destination.topLevelTabIndex()
                val toIdx = targetState.destination.topLevelTabIndex()
                when {
                    motionReduced -> EnterTransition.None
                    fromIdx != null && toIdx != null -> {
                        ravenTabEnterTransition(RavenMotion.computeTabSlideDirection(fromIdx, toIdx))
                    }
                    initialState.destination.hasRoute<RavenRoute.Reader>() &&
                        targetState.destination.hasRoute<RavenRoute.GalleryDetail>() -> ravenModalParentEnterTransition()
                    initialState.destination.isImmersiveModalDestination() -> ravenModalParentEnterTransition()
                    else -> ravenPopParentEnterTransition()
                }
            },
            popExitTransition = {
                val fromIdx = initialState.destination.topLevelTabIndex()
                val toIdx = targetState.destination.topLevelTabIndex()
                when {
                    motionReduced -> ExitTransition.None
                    fromIdx != null && toIdx != null -> {
                        ravenTabExitTransition(RavenMotion.computeTabSlideDirection(fromIdx, toIdx))
                    }
                    initialState.destination.hasRoute<RavenRoute.Reader>() &&
                        targetState.destination.hasRoute<RavenRoute.GalleryDetail>() -> ravenReaderToGalleryExitTransition()
                    initialState.destination.isImmersiveModalDestination() -> ravenModalExitTransition()
                    else -> ravenPopExitTransition()
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .background(LocalRavenColors.current.canvas),
        ) {
            // ---- 5 Primary Top-Level Destinations ----
            composable<RavenRoute.Home> {
                HomeScreen(navigator = browseNavigator)
            }
            composable<RavenRoute.Explore> {
                ExploreScreen(navigator = browseNavigator)
            }
            composable<RavenRoute.Search> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.Search>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
                SearchScreen(navigator = browseNavigator, route = route)
            }
            composable<RavenRoute.Library> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.Library>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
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
            composable<RavenRoute.SiteFeed> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.SiteFeed>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
                SiteFeedScreen(route = route, navigator = browseNavigator)
            }
            composable<RavenRoute.SiteDirectory> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.SiteDirectory>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
                SiteDirectoryScreen(route = route, navigator = browseNavigator)
            }
            composable<RavenRoute.SiteFunctions> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.SiteFunctions>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
                SiteFunctionsScreen(route = route, navigator = browseNavigator)
            }

            // ---- Gallery Detail & Reader Routes ----
            composable<RavenRoute.GalleryDetail>(
                typeMap = mapOf(typeOf<RavenRoute.ReaderParent?>() to ReaderParentNavType),
            ) { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.GalleryDetail>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
                val viewModel: GalleryDetailViewModel = koinViewModel(
                    key = "gallery_detail_${route.siteId}_${route.mediaId}",
                    parameters = { parametersOf(route) },
                )
                GalleryDetailScreen(
                    viewModel = viewModel,
                    navigator = readerNavigator,
                    parent = route.parent,
                )
            }
            composable<RavenRoute.Reader>(
                typeMap = mapOf(typeOf<RavenRoute.ReaderParent?>() to ReaderParentNavType),
            ) { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.Reader>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
                val viewModel: ReaderViewModel = koinViewModel(
                    key = "reader_${route.siteId}_${route.mediaId}_${route.startPage}_${route.offlineOnly}_${route.queueToken.orEmpty()}",
                    parameters = { parametersOf(route) },
                )
                ReaderScreen(
                    viewModel = viewModel,
                    navigator = readerNavigator,
                    parent = route.parent,
                    registerVolumeKeyHandler = hostActions::registerVolumeKeyHandler,
                    registerKeyboardHandler = hostActions::registerReaderKeyboardHandler,
                )
            }

            // ---- 音声（ASMR）播放路由 ----
            composable<RavenRoute.AudioWork> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.AudioWork>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
                val viewModel: AudioWorkViewModel = koinViewModel(
                    key = "audio_work_${route.siteId}_${route.mediaId}",
                    parameters = { parametersOf(route) },
                )
                AudioWorkScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onOpenSearch = { query -> openSearchRoute(query, false, SiteId.of(route.siteId)) },
                    onOpenMedia = { media -> browseNavigator.openMedia(media) },
                )
            }

            // ---- Library Sub-Routes ----
            composable<RavenRoute.Downloads> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.Downloads>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
                LibraryHubScreen(
                    navigator = libraryNavigator,
                    initialTab = if (route.initialTab.equals("favorites", ignoreCase = true)) "favorites" else "downloads",
                    siteId = route.siteId?.takeIf(String::isNotBlank)?.let(SiteId::of),
                )
            }
            composable<RavenRoute.ShelfDetail> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.ShelfDetail>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
                ShelfDetailScreen(shelfId = route.shelfId, navigator = libraryNavigator)
            }
            composable<RavenRoute.SmartShelfDetail> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.SmartShelfDetail>()
                SmartShelfDetailScreen(smartShelfId = route.smartShelfId, navigator = libraryNavigator)
            }
            composable<RavenRoute.Favorites> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.Favorites>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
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
            composable<RavenRoute.Subscriptions> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.Subscriptions>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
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

            // ---- Settings & Workflow Sub-Routes ----
            composable<RavenRoute.Settings> { entry ->
                val route = entry.toRoute<RavenRoute.Settings>()
                val effectiveRoute = if (visibility?.allows(route) == false) {
                    route.copy(diagnosticsSiteId = null)
                } else {
                    route
                }
                SettingsScreen(navigator = settingsNavigator, route = effectiveRoute)
            }
            composable<RavenRoute.SiteAccount> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.SiteAccount>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
                SiteAccountScreen(route = route, navigator = settingsNavigator)
            }
            composable<RavenRoute.BlockedTerms> { backStackEntry ->
                val route = backStackEntry.toRoute<RavenRoute.BlockedTerms>()
                if (visibility?.allows(route) != true) {
                    if (visibility != null) PrivateDestinationUnlock(navController)
                    return@composable
                }
                BlockedTermsScreen(route = route, navigator = settingsNavigator)
            }
            composable<RavenRoute.TagDictionary> {
                TagDictionaryScreen(navigator = settingsNavigator)
            }
            composable<RavenRoute.BackupRestore> { entry ->
                BackupRestoreScreen(navigator = settingsNavigator, route = entry.toRoute())
            }
            composable<RavenRoute.LanSync> {
                LanSyncScreen(navigator = settingsNavigator)
            }
            composable<RavenRoute.Feedback> {
                FeedbackScreen(navigator = settingsNavigator)
            }
            composable<RavenRoute.StorageMigration> {
                StorageMigrationScreen(navigator = settingsNavigator)
            }
            composable<RavenRoute.StorageHealth> {
                StorageHealthScreen(
                    navigator = settingsNavigator,
                    clearDiagnosticLogs = RavenDiagnostics::clear,
                )
            }
            composable<RavenRoute.DuplicateScanner> {
                DuplicateScannerScreen(navigator = settingsNavigator)
            }
        }
    }

    val visibleSharedLink = pendingSharedLink?.takeIf { visibility?.allows(it) == true }
    SharedLinkNavigation(visibleSharedLink, onDismissSharedLink, navController, hostActions, navigateReaderRoute)
}

@Composable
private fun PrivateDestinationUnlock(navController: NavHostController) {
    Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
        RavenSecondaryButton(
            text = "打开隐私设置",
            onClick = { navController.navigate(RavenRoute.Settings(section = "privacy")) },
        )
    }
}
