package com.raven.app.core.designsystem.component

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.raven.app.core.designsystem.motion.runSteppedProgress
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Minimum Hero auto-advance interval when TalkBack / touch exploration is enabled and user unpauses. */
internal const val HERO_TALKBACK_MIN_AUTO_ADVANCE_MS: Long = 12_000L

/** Resolves effective Hero auto-advance interval, enforcing `>= 12_000ms` under touch exploration. */
internal fun resolveHeroAutoAdvanceMillis(
    autoAdvanceMillis: Long,
    touchExplorationEnabled: Boolean,
): Long = when {
    autoAdvanceMillis <= 0L -> autoAdvanceMillis
    touchExplorationEnabled -> maxOf(autoAdvanceMillis, HERO_TALKBACK_MIN_AUTO_ADVANCE_MS)
    else -> autoAdvanceMillis
}

/** Observes [AccessibilityManager.isTouchExplorationEnabled] safely for TalkBack-aware defaults. */
@Composable
fun rememberTouchExplorationEnabled(): Boolean {
    val context = LocalContext.current
    val accessibilityManager = remember(context) {
        runCatching {
            context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        }.getOrNull()
    }
    var enabled by remember(accessibilityManager) {
        mutableStateOf(
            runCatching { accessibilityManager?.isTouchExplorationEnabled == true }.getOrDefault(false),
        )
    }
    DisposableEffect(accessibilityManager) {
        val manager = accessibilityManager ?: return@DisposableEffect onDispose {}
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { active ->
            enabled = active
        }
        runCatching { manager.addTouchExplorationStateChangeListener(listener) }
        onDispose {
            runCatching { manager.removeTouchExplorationStateChangeListener(listener) }
        }
    }
    return enabled
}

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
    val isDragged by pagerState.interactionSource.collectIsDraggedAsState()
    val canAutoAdvance = itemCount > 1 && !paused && !motionReduced &&
        lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && autoAdvanceMillis > 0L
    val progress = remember { mutableFloatStateOf(0f) }

    // Never key LaunchedEffect on pagerState.isScrollInProgress, currentPage, or settledPage:
    // animateScrollToPage mutates those states immediately, which would cancel its own coroutine
    // on the first frame under non-zero MotionDurationScale.
    LaunchedEffect(pagerState, canAutoAdvance, isDragged, itemCount, autoAdvanceMillis) {
        if (!canAutoAdvance || isDragged) {
            progress.floatValue = 0f
            return@LaunchedEffect
        }
        try {
            while (currentCoroutineContext().isActive) {
                if (pagerState.isScrollInProgress) {
                    progress.floatValue = 0f
                    snapshotFlow { pagerState.isScrollInProgress }.first { !it }
                }
                val finished = awaitHeroCountdown(pagerState, autoAdvanceMillis) {
                    progress.floatValue = it
                }
                if (!finished) {
                    progress.floatValue = 0f
                    continue
                }
                val safeCurrent = pagerState.currentPage.coerceIn(0, itemCount - 1)
                val nextPage = (safeCurrent + 1) % itemCount
                try {
                    pagerState.animateScrollToPage(
                        page = nextPage,
                        animationSpec = tween(durationMillis = 420, easing = RavenMotion.FluidEaseOut),
                    )
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
                progress.floatValue = 0f
            }
        } finally {
            progress.floatValue = 0f
        }
    }
    return progress.takeIf { canAutoAdvance }
}

private suspend fun awaitHeroCountdown(
    pagerState: PagerState,
    autoAdvanceMillis: Long,
    onProgress: (Float) -> Unit,
): Boolean = coroutineScope {
    val startPage = pagerState.settledPage
    var completed = false
    val countdown = launch {
        runSteppedProgress(totalMillis = autoAdvanceMillis, onProgress = onProgress)
        completed = true
    }
    val externalInterrupt = launch {
        snapshotFlow { pagerState.isScrollInProgress || pagerState.settledPage != startPage }
            .first { it }
        countdown.cancel()
    }
    countdown.join()
    externalInterrupt.cancel()
    completed
}
