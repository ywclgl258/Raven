package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlin.math.roundToInt

/** Comics may have gaps in the download. Paginated novels have a contiguous, 1-based range. */
@Composable
internal fun rememberPageScrub(
    currentPage: Int,
    totalPages: Int,
    onCommit: (Int) -> Unit,
    pages: List<Int>? = null,
    onPreview: (Int) -> Unit = {},
    onCancel: () -> Unit = {},
): ReaderPageScrubState {
    val maxIndex = ((pages?.size ?: totalPages) - 1).coerceAtLeast(0)
    val current = remember(pages, currentPage, maxIndex) {
        (pages?.indexOf(currentPage) ?: (currentPage - 1)).coerceIn(0, maxIndex)
    }
    fun pageAt(index: Int) = pages?.getOrElse(index) { currentPage } ?: (index + 1)
    var pending by remember(pages, maxIndex) { mutableStateOf<Int?>(null) }
    val interactions = remember(pages, maxIndex) { MutableInteractionSource() }
    val cancel by rememberUpdatedState(onCancel)
    LaunchedEffect(interactions) {
        interactions.interactions.collect { interaction ->
            if (interaction is DragInteraction.Cancel && pending != null) {
                pending = null
                cancel()
            }
        }
    }
    DisposableEffect(interactions) {
        onDispose { if (pending != null) cancel() }
    }
    val index = pending ?: current
    return ReaderPageScrubState(
        pages, currentPage, totalPages, maxIndex, index, pageAt(index), pending != null, interactions,
        preview = { raw ->
            val next = raw.roundToInt().coerceIn(0, maxIndex)
            if (next != pending) {
                pending = next
                onPreview(pageAt(next))
            }
        },
        finish = {
            pending?.let { target ->
                pending = null
                onCommit(pageAt(target))
            }
        },
    )
}

@Composable
internal fun ReaderBottomControlBar(
    uiState: ReaderUiState,
    scrubPreview: ReaderScrubPreview?,
    onScrubCancel: () -> Unit,
    actions: ReaderBottomChromeActions,
) {
    val motionReduced = LocalMotionReduced.current
    val chapterId = uiState.displayMediaId
    val activeChapter = uiState.appendedChapters.firstOrNull { it.mediaId == chapterId }
    val pages = activeChapter?.pageNumbers ?: uiState.pageNumbers
    val totalPages = uiState.displayTotalPages
    val scrub = rememberPageScrub(
        uiState.displayCurrentPage, totalPages, actions.onScrubCommit,
        pages, actions.onScrubPreview, onScrubCancel,
    )
    val displayPage = scrub.displayPage
    val displayPercent = if (totalPages <= 0) 0 else (displayPage * 100L / totalPages).coerceIn(0L, 100L).toInt()

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Floating target page pill shown while dragging scrubber
        AnimatedVisibility(
            visible = scrub.previewing,
            enter = RavenMotion.overlayFadeEnter(motionReduced),
            exit = RavenMotion.overlayFadeExit(motionReduced),
        ) {
            ReaderScrubPreviewCard(
                preview = scrubPreview,
                displayPage = displayPage,
                displayPercent = displayPercent,
                totalPages = totalPages,
            )
        }

        ReaderBottomChromeSurface(
            uiState = uiState,
            actions = actions,
            scrubState = scrub,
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
