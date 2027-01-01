package com.raven.app.feature.reader

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Distinguishes a tap meant to brake a fling scroll from an intentional tap meant to toggle
 * reader chrome or turn a page. Evaluated at pointer-down time so double-tap delays cannot
 * skew the fling-recency check.
 */
internal class FlingBrakeTapGuard(
    private val flingToleranceMs: Long = 120L,
    private val flingAfterDragWindowMs: Long = 1_000L,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private var lastDragAtMs: Long? = null
    private var lastFlingAtMs: Long? = null
    private var armed: Boolean = false

    fun recordScroll(isDrag: Boolean, atMs: Long = clockMs()) {
        if (isDrag) {
            lastDragAtMs = atMs
            lastFlingAtMs = null
            armed = false
            return
        }
        val dragAt = lastDragAtMs
        if (dragAt != null && atMs - dragAt < flingAfterDragWindowMs) {
            lastFlingAtMs = atMs
        }
    }

    fun onPointerDown(atMs: Long = clockMs()) {
        val flingAt = lastFlingAtMs
        armed = flingAt != null && atMs - flingAt <= flingToleranceMs
        lastFlingAtMs = null
    }

    fun consumeTap(): Boolean {
        if (!armed) return false
        armed = false
        return true
    }

    fun reset() {
        lastDragAtMs = null
        lastFlingAtMs = null
        armed = false
    }
}

internal fun Modifier.observeFlingBrakePointerDown(guard: FlingBrakeTapGuard): Modifier =
    pointerInput(guard) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                if (event.changes.any { it.changedToDownIgnoreConsumed() }) {
                    guard.onPointerDown()
                }
            }
        }
    }

@Composable
internal fun ObserveLazyListFlingBrake(
    listState: LazyListState,
    guard: FlingBrakeTapGuard,
) {
    var dragging by remember(listState) { mutableStateOf(false) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    dragging = true
                    guard.recordScroll(isDrag = true)
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> dragging = false
            }
        }
    }
    LaunchedEffect(listState, guard) {
        snapshotFlow {
            Triple(
                listState.isScrollInProgress,
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
            )
        }.distinctUntilChanged().collectLatest { (scrolling, _, _) ->
            if (scrolling) {
                guard.recordScroll(isDrag = dragging)
            }
        }
    }
}
