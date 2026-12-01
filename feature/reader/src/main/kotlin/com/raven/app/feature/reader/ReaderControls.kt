package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import kotlin.math.roundToInt

@Composable
internal fun ReaderBottomControlBar(
    uiState: ReaderUiState,
    scrubPreview: ReaderScrubPreview?,
    onScrubCancel: () -> Unit,
    onScrubPreview: (Int) -> Unit,
    onScrubCommit: (Int) -> Unit,
    onOpenThumbnails: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onToggleSpreadOffset: () -> Unit,
    onToggleModePanel: () -> Unit,
    onToggleBrightnessPanel: () -> Unit,
    onOpenSettings: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onOpenChapters: () -> Unit,
) {
    val motionReduced = LocalMotionReduced.current
    val chapterId = uiState.displayMediaId
    val activeChapter = uiState.appendedChapters.firstOrNull { it.mediaId == chapterId }
    val pages = activeChapter?.pageNumbers ?: uiState.pageNumbers
    val currentPage = uiState.displayCurrentPage
    val totalPages = uiState.displayTotalPages
    val maxIdx = (pages.size - 1).coerceAtLeast(0)
    val currentIdx = remember(pages, currentPage) { pages.indexOf(currentPage).coerceIn(0, maxIdx) }
    val scrubInteractions = remember(chapterId) { MutableInteractionSource() }
    val currentOnScrubCancel by rememberUpdatedState(onScrubCancel)
    val isScrubbingState = remember(chapterId) { mutableStateOf(false) }
    var isScrubbing by isScrubbingState
    val scrubIndexState = remember(chapterId) { mutableIntStateOf(0) }
    var scrubIndex by scrubIndexState
    LaunchedEffect(scrubInteractions) {
        scrubInteractions.interactions.collect { interaction ->
            if (interaction is DragInteraction.Cancel && isScrubbing) {
                isScrubbing = false
                currentOnScrubCancel()
            }
        }
    }
    DisposableEffect(chapterId) {
        onDispose { if (isScrubbing) currentOnScrubCancel() }
    }
    val displayPage = pages.getOrElse(if (isScrubbing) scrubIndex else currentIdx) { currentPage }
    val displayPercent = if (totalPages <= 0) 0 else (displayPage * 100L / totalPages).coerceIn(0L, 100L).toInt()

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Floating target page pill shown while dragging scrubber
        AnimatedVisibility(
            visible = isScrubbing,
            enter = if (motionReduced) EnterTransition.None else fadeIn(tween(100)),
            exit = if (motionReduced) ExitTransition.None else fadeOut(tween(120)),
        ) {
            ReaderScrubPreviewCard(
                preview = scrubPreview,
                displayPage = displayPage,
                displayPercent = displayPercent,
                totalPages = totalPages,
            )
        }

        ReaderBottomChromeSurface(
            uiState, onScrubPreview, onScrubCommit, onOpenThumbnails, onOpenBookmarks,
            onToggleSpreadOffset, onToggleModePanel, onToggleBrightnessPanel, onOpenSettings,
            onPreviousChapter, onNextChapter, onOpenChapters, pages, currentPage, totalPages,
            maxIdx, currentIdx, scrubInteractions, displayPage, isScrubbingState,
            scrubIndexState,
        )
    }
}

@Composable
internal fun StripScrollSettings(
    uiState: ReaderUiState,
    onSmoothStripScrollChange: (Boolean) -> Unit,
    onAutoScrollSpeedChange: (Int) -> Unit,
    onResumeStripScrollAfterTouchChange: (Boolean) -> Unit,
) {
    val speed = uiState.preferences.autoScrollSpeedDp.coerceIn(STRIP_SCROLL_SPEED_RANGE)
    val reducedMotion = LocalMotionReduced.current
    RavenGroupedSwitchRow(
        title = "平滑连续滚动",
        subtitle = if (reducedMotion) "减少动态效果已开启" else null,
        checked = uiState.smoothStripScroll,
        onCheckedChange = onSmoothStripScrollChange,
        enabled = !reducedMotion,
    )
    RavenGroupedDivider()
    RavenGroupedSliderRow(
        title = "滚动速度",
        value = speed.toFloat(),
        onValueChange = { onAutoScrollSpeedChange(it.roundToInt()) },
        valueLabel = "$speed dp/s",
        valueRange = STRIP_SCROLL_SPEED_RANGE.first.toFloat()..STRIP_SCROLL_SPEED_RANGE.last.toFloat(),
        steps = 13,
    )
    RavenGroupedDivider()
    RavenGroupedSwitchRow(
        title = "松手 1.5 秒后继续滚动",
        subtitle = "关闭时，触碰屏幕后需手动重新开启滚动",
        checked = uiState.resumeStripScrollAfterTouch,
        onCheckedChange = onResumeStripScrollAfterTouchChange,
    )
}
