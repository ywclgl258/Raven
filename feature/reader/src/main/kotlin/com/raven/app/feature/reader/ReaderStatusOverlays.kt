package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenFrostedSurface
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun BoxScope.ReaderStatusOverlays(uiState: ReaderUiState, motionReduced: Boolean) {
    val colors = LocalRavenColors.current
    AnimatedVisibility(
        visible = uiState.isChapterTransitionLoading,
        enter = if (motionReduced) EnterTransition.None else fadeIn(tween(120, easing = RavenMotion.HarmonyDecelerationEasing)),
        exit = if (motionReduced) ExitTransition.None else fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing)),
        modifier = Modifier.align(Alignment.Center),
    ) {
        Row(
            modifier = Modifier
                .clip(RavenShapes.PillShape)
                .background(colors.surface1)
                .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenCircularProgress(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = colors.crimson,
            )
            Text(
                text = "正在打开所选话…",
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkPrimary,
            )
        }
    }

    // Corner Status Bar (visible when chrome hidden & configured enabled)
    AnimatedVisibility(
        visible = !uiState.chromeVisible && uiState.showStatusBar && uiState.detail != null,
        enter = if (motionReduced) EnterTransition.None else fadeIn(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)),
        exit = if (motionReduced) ExitTransition.None else fadeOut(tween(100, easing = RavenMotion.HarmonyDecelerationEasing)),
        modifier = Modifier.align(Alignment.BottomEnd),
    ) {
        ReaderStatusBar(
            currentPage = uiState.displayCurrentPage,
            totalPages = uiState.displayTotalPages,
            progressPercent = uiState.progressPercent,
            autoPageIntervalSeconds = uiState.autoPageIntervalSeconds,
            widePageHalf = uiState.currentWidePageHalf,
            smoothStripScroll = uiState.smoothStripScroll,
            autoScrollSpeedDp = uiState.preferences.autoScrollSpeedDp,
        )
    }
}

@Composable
internal fun BoxScope.ReaderAutoWebtoonNotice(uiState: ReaderUiState, viewModel: ReaderViewModel, motionReduced: Boolean) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    AnimatedVisibility(
        visible = uiState.autoWebtoonUndoFromMode != null,
        enter = if (motionReduced) EnterTransition.None else fadeIn(tween(150)) + slideInVertically { -it },
        exit = if (motionReduced) ExitTransition.None else fadeOut(tween(120)) + slideOutVertically { -it },
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = if (uiState.chromeVisible) 92.dp else 44.dp, start = 16.dp, end = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .ravenFrostedSurface(
                    reduceTransparency = reduceTransparency,
                    shape = RavenShapes.PillShape,
                    borderColor = colors.rimHighlight,
                )
                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
                .testTag(ReaderTestTags.READER_AUTO_WEBTOON_BANNER),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "已自动切换条漫",
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkPrimary,
            )
            RavenTextButton(
                text = "切回翻页",
                onClick = viewModel::undoAutoWebtoonSwitch,
                size = RavenButtonSize.Small,
                tone = RavenTextButtonTone.Primary,
            )
        }
    }
}

@Composable
internal fun BoxScope.ReaderExportProgress(uiState: ReaderUiState, motionReduced: Boolean) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val exportText = uiState.exportStatusText
    AnimatedVisibility(
        visible = uiState.isExporting && !exportText.isNullOrBlank(),
        enter = if (motionReduced) EnterTransition.None else fadeIn(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)),
        exit = if (motionReduced) ExitTransition.None else fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing)),
        modifier = Modifier.align(Alignment.Center),
    ) {
        if (!exportText.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .ravenFrostedSurface(
                        reduceTransparency = reduceTransparency,
                        shape = RavenShapes.PillShape,
                    )
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RavenCircularProgress(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = colors.crimson,
                )
                Text(
                    text = exportText,
                    style = MaterialTheme.typography.labelLarge.tabular(),
                    color = colors.inkPrimary,
                )
            }
        }
    }
}

@Composable
internal fun BoxScope.ReaderSnackbar(uiState: ReaderUiState, snackbarHostState: SnackbarHostState) {
    // Snackbar Host (dynamically lifts above serial chapter bar & inline quick panels)
    val snackbarBottomPadding = when {
        !uiState.chromeVisible -> 44.dp
        uiState.activeQuickPanel != ReaderQuickPanel.NONE -> 296.dp
        uiState.isSerialComic -> 208.dp
        else -> 136.dp
    }
    SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(bottom = snackbarBottomPadding),
    )
}
