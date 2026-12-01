package com.raven.app

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.feature.browse.BrowseNavigator
import com.raven.app.feature.library.LibraryNavigator
import com.raven.app.feature.player.AudioWorkScreen
import com.raven.app.feature.player.AudioWorkViewModel
import com.raven.app.feature.reader.GalleryDetailScreen
import com.raven.app.feature.reader.GalleryDetailViewModel
import com.raven.app.feature.reader.ReaderNavigator
import com.raven.app.feature.reader.ReaderScreen
import com.raven.app.feature.reader.ReaderViewModel
import kotlin.reflect.typeOf
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@OptIn(ExperimentalSharedTransitionApi::class)
internal fun NavGraphBuilder.mediaDestinations(
    navController: NavHostController,
    visibilityState: State<PrivateLibraryVisibility?>,
    hostActions: MainActivityHostActions,
    openSearchRoute: (String?, Boolean, SiteId?) -> Unit,
    browseNavigator: BrowseNavigator,
    libraryNavigator: LibraryNavigator,
    readerNavigator: ReaderNavigator,
) {
    privateDestination<RavenRoute.GalleryDetail>(navController, visibilityState, typeMap = mapOf(typeOf<RavenRoute.ReaderParent?>() to ReaderParentNavType)) { route ->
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

    // ---- 音声（ASMR）播放路由 ----
    privateDestination<RavenRoute.AudioWork>(navController, visibilityState) { route ->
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
}
