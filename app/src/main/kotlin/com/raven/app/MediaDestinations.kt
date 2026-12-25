package com.raven.app

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.model.NOVEL_RESUME_DIRECTORY_NOTICE
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.toDirectoryRoute
import com.raven.app.feature.browse.BrowseNavigator
import com.raven.app.feature.library.LibraryNavigator
import com.raven.app.feature.library.openMedia
import com.raven.app.feature.player.AudioWorkScreen
import com.raven.app.feature.player.AudioWorkViewModel
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.reader.GalleryDetailScreen
import com.raven.app.feature.reader.GalleryDetailViewModel
import com.raven.app.feature.reader.ReaderNavigator
import com.raven.app.feature.reader.ReaderScreen
import com.raven.app.feature.reader.ReaderViewModel
import com.raven.app.feature.reader.novel.NovelDetailScreen
import com.raven.app.feature.reader.novel.NovelDetailViewModel
import com.raven.app.feature.reader.novel.NovelReaderScreen
import com.raven.app.feature.reader.novel.NovelReaderViewModel
import kotlin.reflect.typeOf
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

internal fun NavGraphBuilder.mediaDestinations(
    navController: NavHostController,
    visibilityState: State<PrivateLibraryVisibility?>,
    hostActions: MainActivityHostActions,
    browseNavigator: BrowseNavigator,
    libraryNavigator: LibraryNavigator,
    readerNavigator: ReaderNavigator,
) {
    privateDestination<RavenRoute.GalleryDetail>(navController, visibilityState, typeMap = mapOf(typeOf<RavenRoute.ReaderParent?>() to ReaderParentNavType)) { route ->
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
    privateDestination<RavenRoute.Reader>(navController, visibilityState, typeMap = mapOf(typeOf<RavenRoute.ReaderParent?>() to ReaderParentNavType)) { route ->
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

    videoDetailReturnDestination(navController, visibilityState, hostActions::launchPlayer)

    // ---- 音声（ASMR）播放路由 ----
    privateDestination<RavenRoute.AudioWork>(navController, visibilityState) { route ->
        val viewModel: AudioWorkViewModel = koinViewModel(
            key = "audio_work_${route.siteId}_${route.mediaId}_${route.queueToken.orEmpty()}",
            parameters = { parametersOf(route) },
        )
        AudioWorkScreen(
            viewModel = viewModel,
            onOpenQueueItem = { item, token -> libraryNavigator.openMedia(item, queueToken = token) },
            onBack = { navController.popBackStack() },
            onOpenTag = { tag -> readerNavigator.openTagFeed(SiteId.of(route.siteId), tag) },
            onOpenAuthor = { author -> readerNavigator.openAuthorFeed(SiteId.of(route.siteId), author) },
            onOpenTagSearch = { tag, crossSite ->
                readerNavigator.openTagSearch(tag, crossSite = crossSite, sourceSiteId = SiteId.of(route.siteId))
            },
            onOpenAuthorSearch = { author, crossSite ->
                readerNavigator.openAuthorSearch(author, crossSite = crossSite, sourceSiteId = SiteId.of(route.siteId))
            },
            onOpenMedia = { media -> browseNavigator.openMedia(media) },
            showDownloadOptions = route.showDownloadOptions,
        )
    }

    // ---- 轻小说详情与正文阅读路由 ----
    privateDestination<RavenRoute.NovelDetail>(navController, visibilityState) { route ->
        val viewModel: NovelDetailViewModel = koinViewModel(
            key = "novel_detail_${route.siteId}_${route.mediaId}",
            parameters = { parametersOf(route) },
        )
        LaunchedEffect(route.notice) { viewModel.showNotice(route.notice) }
        NovelDetailScreen(
            viewModel = viewModel,
            onOpenChapter = { detail, chapter ->
                navController.navigate(
                    RavenRoute.NovelReader(
                        siteId = route.siteId,
                        mediaId = route.mediaId,
                        novelUrl = detail.item.url,
                        chapterId = chapter.id,
                        chapterUrl = chapter.url,
                        novelTitle = detail.item.title,
                        coverUrl = detail.item.coverUrl,
                        offlineOnly = route.offlineOnly,
                    ),
                ) { launchSingleTop = true }
            },
            onBack = { navController.popBackStack() },
            onAuthorClick = { author -> readerNavigator.openAuthorFeed(SiteId.of(route.siteId), author) },
            onTagClick = { tag -> readerNavigator.openTagFeed(SiteId.of(route.siteId), tag) },
            onAuthorSearch = { author, crossSite ->
                readerNavigator.openAuthorSearch(author, crossSite = crossSite, sourceSiteId = SiteId.of(route.siteId))
            },
            onTagSearch = { tag, crossSite ->
                readerNavigator.openTagSearch(tag, crossSite = crossSite, sourceSiteId = SiteId.of(route.siteId))
            },
        )
    }
    privateDestination<RavenRoute.NovelReader>(navController, visibilityState) { route ->
        val viewModel: NovelReaderViewModel = koinViewModel(
            key = "novel_reader_${route.siteId}_${route.mediaId}_${route.chapterId}",
            parameters = { parametersOf(route) },
        )
        NovelReaderScreen(
            viewModel = viewModel,
            onBack = { navController.popBackStack() },
            navigator = readerNavigator,
            onOpenDirectory = {
                navController.navigate(route.toDirectoryRoute(NOVEL_RESUME_DIRECTORY_NOTICE)) {
                    popUpTo<RavenRoute.NovelReader> { inclusive = true }
                    launchSingleTop = true
                }
            },
            registerVolumeKeyHandler = hostActions::registerVolumeKeyHandler,
        )
    }
}

internal fun NavGraphBuilder.videoDetailReturnDestination(
    navController: NavHostController,
    visibilityState: State<PrivateLibraryVisibility?>,
    launchPlayer: (PlayerLaunchArgs) -> Unit,
) {
    privateDestination<RavenRoute.VideoDetail>(navController, visibilityState) { route ->
        // Predictive Back can compose this entry before the gesture commits.
        val owner = LocalLifecycleOwner.current
        LaunchedEffect(owner, route) {
            owner.lifecycle.withResumed {
                if (navController.currentBackStackEntry == owner && navController.popBackStack()) {
                    launchPlayer(route.toPausedPlayerArgs())
                }
            }
        }
    }
}
