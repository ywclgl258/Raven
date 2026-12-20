package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RAVEN_SLOW_LOAD_MS
import com.raven.app.core.designsystem.component.RavenAnimatedLabel
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenLoadingAction
import com.raven.app.core.designsystem.component.rememberRavenSkeletonVisible
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ReaderMode
import kotlinx.coroutines.flow.SharedFlow

@Composable
internal fun ReaderReadingSurface(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    scrollTouch: StripScrollTouch?,
    keyboardZoomSteps: SharedFlow<Float>,
) {
    when (uiState.preferences.mode) {
        ReaderMode.STRIP -> {
            StripReaderViewport(
                uiState = uiState,
                work = actions.work.collectAsStateWithLifecycle().value,
                onMoreComments = actions.panelActions.openSheet,
                requests = actions.streams.stripScrollRequests,
                scrollTouch = scrollTouch,
                onStripProgressChanged = actions.viewportActions.onStripViewportProgress,
                onSingleTap = actions.pageActions.toggleChrome,
                onRetryPage = actions.pageActions.retryAppendedChapterPage,
                onRetryAppendChapter = actions.pageActions.retryAppendNextChapter,
                onInteractionChanged = actions.pageActions.onInteractionStateChanged,
                onEndReached = actions.pageActions.onStripEndReached,
                onChapterPullReleased = actions.pageActions.onStripChapterPullReleased,
                keyboardZoomSteps = keyboardZoomSteps,
            )
        }
        ReaderMode.LTR, ReaderMode.RTL -> {
            PagedHorizontalViewport(
                reverseLayout = uiState.preferences.mode == ReaderMode.RTL,
                uiState = uiState,
                events = actions.streams.events,
                onLogicalPageChanged = actions.pageActions.onLogicalPageChanged,
                onSingleTap = actions.pageActions.toggleChrome,
                onRetryPage = actions.pageActions.retryPage,
                onZoomedChanged = actions.pageActions.onInteractionStateChanged,
                onPreviousPage = { actions.navigationActions.navigateAdjacentPage(false) },
                onNextPage = { actions.navigationActions.navigateAdjacentPage(true) },
                keyboardZoomSteps = keyboardZoomSteps,
            )
        }
        ReaderMode.SPREAD -> {
            val nav = remember(
                uiState.pageNumbers, uiState.effectiveSpread, uiState.pageAspectRatios,
                uiState.preferences.combineCover, uiState.preferences.spreadPageOffset,
                uiState.preferences.spreadPageShift, uiState.preferences.spreadSoloWidePages,
            ) { uiState.spreadNavigator }
            if (nav != null) {
                SpreadReaderViewport(
                    navigator = nav,
                    uiState = uiState,
                    events = actions.streams.events,
                    onSheetChanged = actions.pageActions.onSpreadSheetChanged,
                    onSingleTap = actions.pageActions.toggleChrome,
                    onRetryPage = actions.pageActions.retryPage,
                    onZoomedChanged = actions.pageActions.onInteractionStateChanged,
                    onPreviousPage = { actions.navigationActions.navigateAdjacentPage(false) },
                    onNextPage = { actions.navigationActions.navigateAdjacentPage(true) },
                    keyboardZoomSteps = keyboardZoomSteps,
                )
            }
        }
    }
}

@Composable
internal fun ReaderContentStage(
    uiState: ReaderUiState,
    navigator: ReaderNavigator,
    actions: ReaderScreenActions,
    scrollTouch: StripScrollTouch?,
    keyboardZoomSteps: SharedFlow<Float>,
) {
    val colors = LocalRavenColors.current
    val readerStageKey = when {
        uiState.isLoading && uiState.detail == null -> "loading"
        uiState.authRequired -> "auth"
        uiState.detail == null || uiState.pageNumbers.isEmpty() -> "error"
        // Keep a single viewport publishing progress during a mode switch.
        else -> "reading"
    }
    RavenContentCrossfade(targetState = readerStageKey) { stage ->
        when (stage) {
            "loading" -> ReaderContentLoading("正在加载图集…", colors.inkSecondary, navigator::navigateBack)
            "auth" -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    ReaderAuthGateCard(
                        siteName = uiState.siteDisplayName,
                        message = uiState.authMessage ?: "阅读该站点图集需要先完成账号登录或导入 Cookie。",
                        onOpenAccount = { navigator.openSiteAccount(uiState.siteId) },
                        onRetry = actions.pageActions.reloadGallery,
                    )
                }
            }
            "error" -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    RavenErrorState(
                        title = if (uiState.challengeRequired) "需安全验证" else "无法打开阅读器",
                        message = uiState.errorMessage ?: "图集暂无可阅读页面，请检查网络或下载完整性。",
                        onRetry = actions.pageActions.reloadGallery,
                        secondaryActionLabel = when {
                            uiState.challengeRequired && uiState.supportsChallengeVerification -> "打开安全验证"
                            uiState.challengeRequired -> "用浏览器打开"
                            else -> "返回"
                        },
                        onSecondaryActionClick = if (uiState.challengeRequired) {
                            { navigator.openSiteChallenge(uiState.siteId, uiState.url) }
                        } else {
                            navigator::navigateBack
                        },
                    )
                }
            }
            else -> {
                ReaderReadingSurface(uiState, actions, scrollTouch, keyboardZoomSteps)
            }
        }
    }
}

@Composable
internal fun ReaderContentLoading(message: String, ink: Color, onBack: () -> Unit) {
    val waiting = rememberRavenSkeletonVisible(RAVEN_SLOW_LOAD_MS)
    val colors = LocalRavenColors.current
    Box(Modifier.fillMaxSize().testTag("reader_content_loading"), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RavenCircularProgress(color = colors.crimson, trackColor = colors.surface3)
            RavenAnimatedLabel(if (waiting) "站点响应较慢，仍在加载…" else message, contentAlignment = Alignment.Center) {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = ink)
            }
            RavenLoadingAction(waiting, text = "返回", onClick = onBack)
        }
    }
}
