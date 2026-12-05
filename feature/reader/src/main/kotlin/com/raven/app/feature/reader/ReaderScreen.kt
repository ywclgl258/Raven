package com.raven.app.feature.reader

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.key
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import kotlinx.coroutines.flow.MutableSharedFlow

@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    navigator: ReaderNavigator,
    modifier: Modifier = Modifier,
    parent: RavenRoute.ReaderParent? = null,
    registerVolumeKeyHandler: (((up: Boolean, isLongPress: Boolean) -> Boolean)?) -> Unit = {},
    registerKeyboardHandler: ((AndroidKeyEvent) -> Boolean) -> (() -> Unit) = { {} },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ChallengeAutoRetry(
        siteId = uiState.siteId,
        challengeRequired = uiState.challengeRequired,
        onRetry = { viewModel.loadGallery(forceRefresh = true) },
    )
    val motionReduced = LocalMotionReduced.current
    val smoothEnabled = uiState.smoothStripScroll && uiState.preferences.mode == ReaderMode.STRIP && !motionReduced
    val scrollTouch = remember(viewModel, smoothEnabled) { if (smoothEnabled) StripScrollTouch() else null }
    LaunchedEffect(motionReduced, uiState.preferences.mode) {
        if (motionReduced || uiState.preferences.mode != ReaderMode.STRIP) viewModel.setSmoothStripScroll(false)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val focusRequester = remember { FocusRequester() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val keyboardZoomSteps = remember { MutableSharedFlow<Float>(extraBufferCapacity = 4) }
    val keyboardHandler: (AndroidKeyEvent) -> Boolean = { event ->
        handleReaderKeyboardEvent(event, viewModel, lifecycleOwner.lifecycle, keyboardZoomSteps)
    }
    ReaderWindowEffects(uiState, viewModel, navigator, keyboardHandler, registerVolumeKeyHandler, registerKeyboardHandler)
    ReaderNotices(uiState, viewModel, snackbarHostState)
    ReaderEventEffects(viewModel, navigator, parent)
    val openWorkDetail = { openReaderWorkDetail(uiState, viewModel, navigator, parent) }
    // Request focus so Compose preview key events capture hardware volume keys when active.
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    ReaderViewportLayout(uiState, viewModel, navigator, modifier, scrollTouch, keyboardZoomSteps, focusRequester, snackbarHostState, keyboardHandler, openWorkDetail, motionReduced)
    ReaderScreenSheets(uiState, viewModel, openWorkDetail)
    ReaderTutorial(uiState, viewModel)
}

private fun openReaderWorkDetail(
    uiState: ReaderUiState,
    viewModel: ReaderViewModel,
    navigator: ReaderNavigator,
    parent: RavenRoute.ReaderParent?,
) {
    val detail = uiState.activeDetail ?: uiState.detail
    val activeParent = parent ?: detail?.let { resolveReaderParent(it, null) }
    val targetSiteId = detail?.item?.siteId ?: uiState.siteId
    val targetMediaId = activeParent?.seriesId?.takeIf(String::isNotBlank)
        ?: detail?.item?.id?.takeIf(String::isNotBlank)
        ?: uiState.displayMediaId
    val targetUrl = activeParent?.url?.takeIf(String::isNotBlank)
        ?: detail?.item?.url?.takeIf(String::isNotBlank)
        ?: uiState.activeUrl
    viewModel.dismissSheet()
    navigator.openGallery(
        siteId = targetSiteId,
        mediaId = targetMediaId,
        url = targetUrl,
        offlineOnly = uiState.offlineOnly,
        queueToken = null,
        parent = activeParent,
    )
}
