package com.raven.app.core.designsystem.component

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.raven.app.core.designsystem.motion.runSteppedProgress

@Composable
internal fun HeroPageChangeEffect(
    pagerState: PagerState,
    itemCount: Int,
    onCurrentPageChanged: ((Int) -> Unit)?,
) {
    val latestOnCurrentPageChanged by rememberUpdatedState(onCurrentPageChanged)
    val hasPageChangeListener = onCurrentPageChanged != null
    LaunchedEffect(hasPageChangeListener, pagerState.currentPage, itemCount) {
        if (hasPageChangeListener && itemCount > 0) {
            latestOnCurrentPageChanged?.invoke(pagerState.currentPage.coerceIn(0, itemCount - 1))
        }
    }
}

/** Returns countdown progress for drawing while automatic paging is available. */
@Composable
internal fun rememberHeroAutoAdvanceProgress(
    pagerState: PagerState,
    itemCount: Int,
    paused: Boolean,
    motionReduced: Boolean,
    autoAdvanceMillis: Long,
): FloatState? {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val canAutoAdvance = itemCount > 1 && !paused && !motionReduced &&
        lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && autoAdvanceMillis > 0L
    val progress = remember { mutableFloatStateOf(0f) }

    // An in-flight countdown keeps its interval until the next page or eligibility change.
    LaunchedEffect(canAutoAdvance, pagerState.currentPage, pagerState.isScrollInProgress, itemCount) {
        if (canAutoAdvance && !pagerState.isScrollInProgress) {
            runSteppedProgress(totalMillis = autoAdvanceMillis) { progress.floatValue = it }
            val nextPage = (pagerState.currentPage + 1) % itemCount
            pagerState.animateScrollToPage(nextPage)
        } else {
            progress.floatValue = 0f
        }
    }
    return progress.takeIf { canAutoAdvance }
}
