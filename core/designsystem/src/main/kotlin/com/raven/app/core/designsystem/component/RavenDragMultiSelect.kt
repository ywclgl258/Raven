package com.raven.app.core.designsystem.component

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect

/**
 * Computes the inclusive selection [IntRange] between [anchorIndex] and [currentIndex]
 * regardless of drag direction (ascending or descending).
 */
fun computeDragSelectRange(anchorIndex: Int, currentIndex: Int): IntRange =
    if (anchorIndex <= currentIndex) anchorIndex..currentIndex else currentIndex..anchorIndex

/**
 * Generic long-press + slide drag multi-select modifier.
 *
 * Initiates a drag selection on long-press over an item resolved by [itemIndexAtPosition],
 * emits subtle tactile feedback via [LocalRavenFeedback] whenever the pointer crosses into a new
 * item index, and reports the continuous anchor/current indices via [onDragRangeChanged].
 */
fun Modifier.ravenDragMultiSelect(
    enabled: Boolean = true,
    itemIndexAtPosition: (Offset) -> Int?,
    onDragStart: (anchorIndex: Int) -> Unit,
    onDragRangeChanged: (anchorIndex: Int, currentIndex: Int) -> Unit,
    onDragEnd: () -> Unit = {},
): Modifier = composed {
    if (!enabled) return@composed this
    val feedback = LocalRavenFeedback.current
    val currentLookup by rememberUpdatedState(itemIndexAtPosition)
    val currentOnStart by rememberUpdatedState(onDragStart)
    val currentOnRangeChanged by rememberUpdatedState(onDragRangeChanged)
    val currentOnEnd by rememberUpdatedState(onDragEnd)

    this.pointerInput(enabled) {
        var anchorIndex: Int? = null
        var lastHitIndex: Int? = null

        detectDragGesturesAfterLongPress(
            onDragStart = { startOffset ->
                val hit = currentLookup(startOffset)
                if (hit != null) {
                    anchorIndex = hit
                    lastHitIndex = hit
                    feedback.perform(RavenFeedbackEffect.TOGGLE_ON, hapticOnly = true)
                    currentOnStart(hit)
                }
            },
            onDrag = { change, _ ->
                val anchor = anchorIndex ?: return@detectDragGesturesAfterLongPress
                val hit = currentLookup(change.position)
                if (hit != null && hit != lastHitIndex) {
                    lastHitIndex = hit
                    feedback.perform(RavenFeedbackEffect.TAB_SWITCH, hapticOnly = true)
                    currentOnRangeChanged(anchor, hit)
                }
                change.consume()
            },
            onDragEnd = {
                if (anchorIndex != null) {
                    anchorIndex = null
                    lastHitIndex = null
                    currentOnEnd()
                }
            },
            onDragCancel = {
                if (anchorIndex != null) {
                    anchorIndex = null
                    lastHitIndex = null
                    currentOnEnd()
                }
            },
        )
    }
}

/**
 * Convenience [ravenDragMultiSelect] overload bound directly to a [LazyGridState].
 */
fun Modifier.ravenDragMultiSelect(
    gridState: LazyGridState,
    enabled: Boolean = true,
    onDragStart: (anchorIndex: Int) -> Unit,
    onDragRangeChanged: (anchorIndex: Int, currentIndex: Int) -> Unit,
    onDragEnd: () -> Unit = {},
): Modifier = ravenDragMultiSelect(
    enabled = enabled,
    itemIndexAtPosition = { offset ->
        val x = offset.x.toInt()
        val y = offset.y.toInt()
        gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
            x in item.offset.x until (item.offset.x + item.size.width) &&
                y in item.offset.y until (item.offset.y + item.size.height)
        }?.index
    },
    onDragStart = onDragStart,
    onDragRangeChanged = onDragRangeChanged,
    onDragEnd = onDragEnd,
)

/**
 * Convenience [ravenDragMultiSelect] overload bound directly to a [LazyStaggeredGridState].
 */
fun Modifier.ravenDragMultiSelect(
    staggeredGridState: LazyStaggeredGridState,
    enabled: Boolean = true,
    onDragStart: (anchorIndex: Int) -> Unit,
    onDragRangeChanged: (anchorIndex: Int, currentIndex: Int) -> Unit,
    onDragEnd: () -> Unit = {},
): Modifier = ravenDragMultiSelect(
    enabled = enabled,
    itemIndexAtPosition = { offset ->
        val x = offset.x.toInt()
        val y = offset.y.toInt()
        staggeredGridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
            x in item.offset.x until (item.offset.x + item.size.width) &&
                y in item.offset.y until (item.offset.y + item.size.height)
        }?.index
    },
    onDragStart = onDragStart,
    onDragRangeChanged = onDragRangeChanged,
    onDragEnd = onDragEnd,
)

/**
 * Convenience [ravenDragMultiSelect] overload bound directly to a vertical [LazyListState].
 */
fun Modifier.ravenDragMultiSelect(
    listState: LazyListState,
    enabled: Boolean = true,
    onDragStart: (anchorIndex: Int) -> Unit,
    onDragRangeChanged: (anchorIndex: Int, currentIndex: Int) -> Unit,
    onDragEnd: () -> Unit = {},
): Modifier = ravenDragMultiSelect(
    enabled = enabled,
    itemIndexAtPosition = { offset ->
        val y = offset.y.toInt()
        listState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
            y in item.offset until (item.offset + item.size)
        }?.index
    },
    onDragStart = onDragStart,
    onDragRangeChanged = onDragRangeChanged,
    onDragEnd = onDragEnd,
)
