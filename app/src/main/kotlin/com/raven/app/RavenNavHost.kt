package com.raven.app

import android.net.Uri
import android.os.Build
import android.os.Bundle
import kotlin.reflect.typeOf
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenTopDestination
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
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
import com.raven.app.feature.browse.ExploreScreen
import com.raven.app.feature.browse.HomeScreen
import com.raven.app.feature.browse.SearchScreen
import com.raven.app.feature.browse.SiteDirectoryScreen
import com.raven.app.feature.browse.SiteFeedScreen
import com.raven.app.feature.browse.SiteFunctionsScreen
import com.raven.app.feature.library.HistoryScreen
import com.raven.app.feature.library.LibraryHubScreen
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
import com.raven.app.feature.reader.ReaderWindowSession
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
 * Root Compose shell hosting [RavenAdaptiveScaffold], the complete 31-destination Type-Safe [NavHost],
 * and incoming shared-URL confirmation bottom sheet.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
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
    onExitIncognito: (() -> Unit)? = null,
    safeCoverMode: Boolean = false,
    onToggleSafeCoverMode: (() -> Unit)? = null,
    navController: NavHostController = rememberNavController(),
    privateLibrary: PrivateLibraryAccess,
) {
    val visibility by remember(privateLibrary) { privateLibrary.observe() }
        .collectAsState(initial = privateLibrary.snapshot())
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    val activeTopDestination: RavenTopDestination? =
        if (navBackStackEntry == null) {
            RavenTopDestination.HOME
        } else {
            navBackStackEntry?.resolveTopLevelDestination()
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

    val browseNavigator = rememberRavenBrowseNavigator(
        navController = navController,
        hostActions = hostActions,
        openSearchRoute = openSearchRoute,
        navigateReaderRoute = navigateReaderRoute,
        onToggleSafeCoverMode = onToggleSafeCoverMode,
    )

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

            override fun openQueueAudioWork(
                siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String,
                offlineOnly: Boolean, queueToken: String,
            ) {
                if (!offlineOnly) libraryNavigator.openAudioWork(siteId, mediaId, url, title, coverUrl, queueToken)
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

            override fun openSiteChallenge(siteId: SiteId, targetUrl: String?) {
                hostActions.launchChallengeVerification(siteId, targetUrl)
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

            override fun acquireWindowSession(
                sessionToken: String,
                fallbackRegisterVolumeKeyHandler: (((up: Boolean, isLongPress: Boolean) -> Boolean)?) -> Unit,
            ): ReaderWindowSession = hostActions.acquireReaderWindowSession(sessionToken)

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
    val predictiveBackSpec = remember(motionReduced) {
        WindowExperienceController.resolvePredictiveBackTransitionSpec(
            sdkInt = Build.VERSION.SDK_INT,
            motionReduced = motionReduced,
        )
    }

    RavenAdaptiveScaffold(
        currentDestination = activeTopDestination ?: lastTopDestination,
        onDestinationSelected = selectTopDestination,
        showNavigation = activeTopDestination != null,
        badges = badges,
        isIncognito = isIncognito,
        onExitIncognito = onExitIncognito,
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
        val navHostBlock: @Composable () -> Unit = {
            NavHost(
                navController = navController,
                startDestination = RavenRoute.Home,
                enterTransition = {
                    val fromIdx = initialState.topLevelTabIndex()
                    val toIdx = targetState.topLevelTabIndex()
                    when {
                        motionReduced -> EnterTransition.None
                        fromIdx != null && toIdx != null -> {
                            ravenTabEnterTransition(RavenMotion.computeTabSlideDirection(fromIdx, toIdx))
                        }
                        targetState.isTopLevelTabDestination() -> ravenTabEnterTransition(direction = 0)
                        initialState.destination.hasRoute<RavenRoute.GalleryDetail>() &&
                            targetState.destination.hasRoute<RavenRoute.Reader>() -> ravenGalleryToReaderEnterTransition()
                        targetState.destination.isImmersiveModalDestination() -> ravenModalEnterTransition()
                        else -> ravenPushEnterTransition()
                    }
                },
                exitTransition = {
                    val fromIdx = initialState.topLevelTabIndex()
                    val toIdx = targetState.topLevelTabIndex()
                    when {
                        motionReduced -> ExitTransition.None
                        fromIdx != null && toIdx != null -> {
                            ravenTabExitTransition(RavenMotion.computeTabSlideDirection(fromIdx, toIdx))
                        }
                        targetState.isTopLevelTabDestination() -> ravenTabExitTransition(direction = 0)
                        initialState.destination.hasRoute<RavenRoute.GalleryDetail>() &&
                            targetState.destination.hasRoute<RavenRoute.Reader>() -> ravenModalParentExitTransition()
                        targetState.destination.isImmersiveModalDestination() -> ravenModalParentExitTransition()
                        else -> ravenPushParentExitTransition()
                    }
                },
                popEnterTransition = {
                    val fromIdx = initialState.topLevelTabIndex()
                    val toIdx = targetState.topLevelTabIndex()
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
                    val fromIdx = initialState.topLevelTabIndex()
                    val toIdx = targetState.topLevelTabIndex()
                    when {
                        motionReduced -> ExitTransition.None
                        fromIdx != null && toIdx != null -> {
                            ravenTabExitTransition(RavenMotion.computeTabSlideDirection(fromIdx, toIdx))
                        }
                        initialState.destination.hasRoute<RavenRoute.Reader>() &&
                            targetState.destination.hasRoute<RavenRoute.GalleryDetail>() -> ravenReaderToGalleryExitTransition()
                        initialState.destination.isImmersiveModalDestination() -> ravenModalExitTransition()
                        predictiveBackSpec.usePredictiveScale -> ravenPredictivePopExitTransition(predictiveBackSpec)
                        else -> ravenPopExitTransition()
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .background(LocalRavenColors.current.canvas),
            ) {
                // ---- 5 Primary Top-Level Destinations ----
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
                composable<RavenRoute.Search> { backStackEntry ->
                    val route = backStackEntry.toRoute<RavenRoute.Search>()
                    if (visibility?.allows(route) != true) {
                        if (visibility != null) PrivateDestinationUnlock(navController)
                        return@composable
                    }
                    CompositionLocalProvider(LocalRavenAnimatedVisibilityScope provides this) {
                        SearchScreen(
                            navigator = browseNavigator,
                            route = route,
                            safeCoverMode = safeCoverMode,
                            onToggleSafeCoverMode = onToggleSafeCoverMode,
                        )
                    }
                }
                composable<RavenRoute.Library> { backStackEntry ->
                    val route = backStackEntry.toRoute<RavenRoute.Library>()
                    if (visibility?.allows(route) != true) {
                        if (visibility != null) PrivateDestinationUnlock(navController)
                        return@composable
                    }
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
                composable<RavenRoute.SiteFeed> { backStackEntry ->
                    val route = backStackEntry.toRoute<RavenRoute.SiteFeed>()
                    if (visibility?.allows(route) != true) {
                        if (visibility != null) PrivateDestinationUnlock(navController)
                        return@composable
                    }
                    WithRavenAnimatedVisibilityScope {
                        SiteFeedScreen(route = route, navigator = browseNavigator)
                    }
                }
                composable<RavenRoute.SiteDirectory> { backStackEntry ->
                    val route = backStackEntry.toRoute<RavenRoute.SiteDirectory>()
                    if (visibility?.allows(route) != true) {
                        if (visibility != null) PrivateDestinationUnlock(navController)
                        return@composable
                    }
                    WithRavenAnimatedVisibilityScope {
                        SiteDirectoryScreen(route = route, navigator = browseNavigator)
                    }
                }
                composable<RavenRoute.SiteFunctions> { backStackEntry ->
                    val route = backStackEntry.toRoute<RavenRoute.SiteFunctions>()
                    if (visibility?.allows(route) != true) {
                        if (visibility != null) PrivateDestinationUnlock(navController)
                        return@composable
                    }
                    WithRavenAnimatedVisibilityScope {
                        SiteFunctionsScreen(route = route, navigator = browseNavigator)
                    }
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
                    CompositionLocalProvider(LocalRavenAnimatedVisibilityScope provides this) {
                        GalleryDetailScreen(
                            viewModel = viewModel,
                            navigator = readerNavigator,
                            parent = route.parent,
                        )
                    }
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
                        key = "audio_work_${route.siteId}_${route.mediaId}_${route.queueToken.orEmpty()}",
                        parameters = { parametersOf(route) },
                    )
                    CompositionLocalProvider(LocalRavenAnimatedVisibilityScope provides this) {
                        AudioWorkScreen(
                            viewModel = viewModel,
                            onOpenQueueItem = { item, token -> libraryNavigator.openMedia(item, queueToken = token) },
                            onBack = { navController.popBackStack() },
                            onOpenSearch = { query -> openSearchRoute(query, false, SiteId.of(route.siteId)) },
                            onOpenMedia = { media -> browseNavigator.openMedia(media) },
                        )
                    }
                }

                // ---- Library Sub-Routes ----
                composable<RavenRoute.Downloads> { backStackEntry ->
                    val route = backStackEntry.toRoute<RavenRoute.Downloads>()
                    if (visibility?.allows(route) != true) {
                        if (visibility != null) PrivateDestinationUnlock(navController)
                        return@composable
                    }
                    WithRavenAnimatedVisibilityScope {
                        LibraryHubScreen(
                            navigator = libraryNavigator,
                            initialTab = if (route.initialTab.equals("favorites", ignoreCase = true)) "favorites" else "downloads",
                            siteId = route.siteId?.takeIf(String::isNotBlank)?.let(SiteId::of),
                        )
                    }
                }
                composable<RavenRoute.ShelfDetail> { backStackEntry ->
                    val route = backStackEntry.toRoute<RavenRoute.ShelfDetail>()
                    if (visibility?.allows(route) != true) {
                        if (visibility != null) PrivateDestinationUnlock(navController)
                        return@composable
                    }
                    WithRavenAnimatedVisibilityScope {
                        ShelfDetailScreen(shelfId = route.shelfId, navigator = libraryNavigator)
                    }
                }
                composable<RavenRoute.SmartShelfDetail> { backStackEntry ->
                    val route = backStackEntry.toRoute<RavenRoute.SmartShelfDetail>()
                    WithRavenAnimatedVisibilityScope {
                        SmartShelfDetailScreen(smartShelfId = route.smartShelfId, navigator = libraryNavigator)
                    }
                }
                composable<RavenRoute.Favorites> { backStackEntry ->
                    val route = backStackEntry.toRoute<RavenRoute.Favorites>()
                    if (visibility?.allows(route) != true) {
                        if (visibility != null) PrivateDestinationUnlock(navController)
                        return@composable
                    }
                    WithRavenAnimatedVisibilityScope {
                        LibraryHubScreen(
                            navigator = libraryNavigator,
                            initialTab = "favorites",
                            siteId = route.siteId?.takeIf(String::isNotBlank)?.let(SiteId::of),
                        )
                    }
                }
                composable<RavenRoute.Stats> {
                    StatsScreen(navigator = libraryNavigator)
                }
                composable<RavenRoute.History> {
                    WithRavenAnimatedVisibilityScope {
                        HistoryScreen(navigator = libraryNavigator)
                    }
                }
                composable<RavenRoute.ImageFavorites> {
                    WithRavenAnimatedVisibilityScope {
                        LibraryHubScreen(navigator = libraryNavigator, initialTab = "images")
                    }
                }
                composable<RavenRoute.Subscriptions> { backStackEntry ->
                    val route = backStackEntry.toRoute<RavenRoute.Subscriptions>()
                    if (visibility?.allows(route) != true) {
                        if (visibility != null) PrivateDestinationUnlock(navController)
                        return@composable
                    }
                    val initialSiteId = route.siteId?.takeIf { it.isNotBlank() }?.let(SiteId::of)
                    WithRavenAnimatedVisibilityScope {
                        SubscriptionsUpdatesScreen(
                            navigator = libraryNavigator,
                            initialPane = SubscriptionsUpdatesPane.SUBSCRIPTIONS,
                            initialSiteId = initialSiteId,
                        )
                    }
                }
                composable<RavenRoute.GlobalInbox> {
                    WithRavenAnimatedVisibilityScope {
                        SubscriptionsUpdatesScreen(navigator = libraryNavigator)
                    }
                }
                composable<RavenRoute.LocalLibrary> {
                    WithRavenAnimatedVisibilityScope {
                        LibraryHubScreen(navigator = libraryNavigator, initialTab = "local")
                    }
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
        RouteTransitionFrameRateHost(routeKey = navBackStackEntry?.id) {
            if (motionReduced) {
                CompositionLocalProvider(LocalRavenSharedTransitionScope provides null) {
                    navHostBlock()
                }
            } else {
                SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalRavenSharedTransitionScope provides this) {
                        navHostBlock()
                    }
                }
            }
        }
    }

    val visibleSharedLink = pendingSharedLink?.takeIf { visibility?.allows(it) == true }
    SharedLinkNavigation(visibleSharedLink, onDismissSharedLink, navController, hostActions, navigateReaderRoute)
}

@Composable
private fun AnimatedVisibilityScope.WithRavenAnimatedVisibilityScope(
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalRavenAnimatedVisibilityScope provides this, content = content)
}

/**
 * Android 14+ predictive-back pop-exit transition: scales down smoothly while sliding partially
 * along the back gesture so the underlying screen reveals naturally under seekable gesture tracking.
 */
private fun ravenPredictivePopExitTransition(
    spec: PredictiveBackTransitionSpec,
): ExitTransition {
    val divisor = spec.exitSlideDivisor.coerceAtLeast(1)
    return scaleOut(
        targetScale = spec.exitTargetScale,
        animationSpec = tween(
            durationMillis = RavenMotion.POP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
    ) + slideOutHorizontally(
        animationSpec = tween(
            durationMillis = RavenMotion.POP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        targetOffsetX = { fullWidth -> fullWidth / divisor },
    ) + fadeOut(
        animationSpec = tween(
            durationMillis = RavenMotion.POP_TRANSITION_DURATION_MS,
            easing = RavenMotion.HarmonyDecelerationEasing,
        ),
        targetAlpha = spec.exitTargetAlpha,
    )
}

/**
 * Votes peak refresh over the nav host for one route-transition window. Touch boost already covers
 * taps inside the app window, but 3-button-nav back, hardware keys, deep links and programmatic
 * navigation start push/pop/shared-element transitions without it, and ARR panels would otherwise
 * render those large animations at the default (often 60Hz) category.
 */
@Composable
private fun RouteTransitionFrameRateHost(routeKey: Any?, content: @Composable () -> Unit) {
    val boosting = rememberRavenMotionBoost(trigger = routeKey)
    Box(modifier = Modifier.fillMaxSize().ravenMotionFrameRate(active = boosting)) {
        content()
    }
}

@Composable
private fun PrivateDestinationUnlock(navController: NavHostController) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        RavenTopBar(
            title = "隐私保护",
            navigationIcon = {
                RavenIconButton(
                    icon = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = "返回",
                    onClick = { navController.popBackStack() },
                )
            },
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            RavenEmptyState(
                icon = RavenIcons.Outlined.Lock,
                title = "内容已隐藏",
                message = "当前内容受隐私空间保护，解锁后可继续查看",
                actionLabel = "前往隐私设置",
                onActionClick = {
                    navController.navigate(RavenRoute.Settings(section = "privacy")) {
                        launchSingleTop = true
                    }
                },
            )
        }
    }
}
