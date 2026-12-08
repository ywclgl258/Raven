package com.raven.app.feature.player

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex

/**
 * Long-press drag reorder list used by the queue sheets. Drag the provided [handle] modifier; the
 * approximate row height drives the target index and the caller applies the move to its own model.
 */
@Composable
internal fun <T> AudioReorderList(
    items: List<T>,
    onMove: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
    itemContent: @Composable (index: Int, item: T, handle: Modifier) -> Unit,
) {
    var dragging by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var rowHeightPx by remember { mutableIntStateOf(1) }
    Column(modifier.verticalScroll(rememberScrollState())) {
        items.forEachIndexed { index, item ->
            val active = dragging == index
            val handle = Modifier.pointerInput(items.size, index) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        dragging = index
                        dragOffset = 0f
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        dragOffset += amount.y
                    },
                    onDragEnd = {
                        val target = resolveAudioReorderTarget(index, dragOffset, rowHeightPx, items.size)
                        dragging = null
                        dragOffset = 0f
                        if (target != index) onMove(index, target)
                    },
                    onDragCancel = {
                        dragging = null
                        dragOffset = 0f
                    },
                )
            }
            Box(
                modifier = Modifier
                    .zIndex(if (active) 1f else 0f)
                    .graphicsLayer { translationY = if (active) dragOffset else 0f }
                    .onSizeChanged { rowHeightPx = it.height },
            ) {
                itemContent(index, item, handle)
            }
        }
    }
}
