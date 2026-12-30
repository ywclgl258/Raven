package com.raven.app.feature.browse

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackController
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import kotlin.math.roundToInt

/**
 * Pinned tile grid that supports long-press drag reordering while keeping the current
 * `verticalScroll` sheet layout. Tiles live inside fixed rows of [columns]; a drag is translated
 * into a source/target slot index and committed on release. Screen-reader users get
 * "move up / move down" actions on each tile so reordering stays reachable without a drag.
 */
@Composable
internal fun SiteSwitcherReorderablePinnedGrid(
    sites: List<SiteDescriptor>, columns: Int, tiles: SiteTileOptions, reorderEnabled: Boolean,
    onReorder: (List<SiteDescriptor>) -> Unit, onDragOrderChanged: (List<SiteId>?) -> Unit,
) {
    val feedback = LocalRavenFeedback.current
    val density = LocalDensity.current
    val gapPx = remember(density) { with(density) { 8.dp.toPx() } }
    var measuredRowHeightPx by remember(density) { mutableFloatStateOf(with(density) { 56.dp.toPx() }) }
    val rowStridePx = (measuredRowHeightPx + gapPx).coerceAtLeast(1f)
    val drag = remember { PinnedSiteDrag() }
    val safeColumns = columns.coerceAtLeast(1)
    val rows = remember(sites, safeColumns) { sites.chunked(safeColumns) }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columnStridePx = remember(maxWidth, safeColumns, density) {
            with(density) {
                (((maxWidth - 8.dp * (safeColumns - 1)) / safeColumns).coerceAtLeast(64.dp) + 8.dp).toPx()
            }.coerceAtLeast(1f)
        }
        val slots = PinnedGridSlots(safeColumns, sites.size, rowStridePx, columnStridePx)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEachIndexed { rowIndex, rowSites ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .then(
                            if (rowIndex == 0) {
                                Modifier.onSizeChanged { size ->
                                    if (size.height > 0) measuredRowHeightPx = size.height.toFloat()
                                }
                            } else {
                                Modifier
                            },
                        ),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowSites.forEachIndexed { colIndex, site ->
                        val flatIndex = rowIndex * safeColumns + colIndex
                        val dragging = drag.index == flatIndex
                        val dropTarget = drag.target == flatIndex && drag.index != null && !dragging
                        val dragModifier = if (reorderEnabled) {
                            Modifier.reorderPinnedSite(sites, flatIndex, slots, drag, feedback, onReorder, onDragOrderChanged)
                        } else Modifier
                        Box(
                            modifier = Modifier.weight(1f).zIndex(if (dragging) 1f else 0f).graphicsLayer {
                                if (dragging) {
                                    translationX = drag.offset.x
                                    translationY = drag.offset.y
                                    scaleX = 1.04f
                                    scaleY = 1.04f
                                    shadowElevation = gapPx
                                }
                            }.then(dragModifier),
                        ) {
                            SiteSwitcherTile(
                                site, tiles, Modifier.fillMaxWidth(), reorderEnabled, dropTarget,
                                if (reorderEnabled) reorderActions(sites, site, onReorder) else emptyList(),
                                category = SiteSwitcherCategory.entries.firstOrNull {
                                    it != SiteSwitcherCategory.ALL && it.includes(site)
                                },
                            )
                        }
                    }
                    repeat(safeColumns - rowSites.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private fun Modifier.reorderPinnedSite(
    sites: List<SiteDescriptor>, index: Int, slots: PinnedGridSlots, drag: PinnedSiteDrag, feedback: RavenFeedbackController,
    onReorder: (List<SiteDescriptor>) -> Unit, onDragOrderChanged: (List<SiteId>?) -> Unit,
) = pointerInput(sites, slots) {
    fun stop() {
        drag.clear()
        onDragOrderChanged(null)
    }
    detectDragGesturesAfterLongPress(
        onDragStart = {
            drag.start(index)
            feedback.perform(RavenFeedbackEffect.LONG_PRESS)
            onDragOrderChanged(sites.map { it.id })
        },
        onDrag = { change, amount ->
            change.consume()
            drag.move(index, amount, slots)
        },
        onDragEnd = {
            drag.index?.let { from ->
                val safeFrom = from.coerceIn(sites.indices)
                val to = slots.target(safeFrom, drag.offset)
                if (to != safeFrom) {
                    feedback.perform(RavenFeedbackEffect.LONG_PRESS)
                    onReorder(SiteOrdering.moveGeneric(sites, safeFrom, to))
                }
            }
            stop()
        },
        onDragCancel = ::stop,
    )
}

private fun reorderActions(
    sites: List<SiteDescriptor>,
    site: SiteDescriptor,
    onReorder: (List<SiteDescriptor>) -> Unit,
): List<CustomAccessibilityAction> {
    val index = sites.indexOfFirst { it.id == site.id }
    if (index < 0) return emptyList()
    return buildList {
        fun move(label: String, target: Int) {
            if (target in sites.indices) add(CustomAccessibilityAction("$label ${site.shortName}") {
                onReorder(SiteOrdering.moveGeneric(sites, index, target))
                true
            })
        }
        move("上移", index - 1)
        move("下移", index + 1)
    }
}

internal class PinnedSiteDrag {
    var index by mutableStateOf<Int?>(null)
        private set
    var target by mutableStateOf<Int?>(null)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    fun start(index: Int) {
        this.index = index
        target = index
        offset = Offset.Zero
    }

    fun move(from: Int, delta: Offset, slots: PinnedGridSlots) {
        offset += delta
        target = slots.target(from, offset)
    }

    fun clear() {
        index = null
        target = null
        offset = Offset.Zero
    }
}

internal data class PinnedGridSlots(val columns: Int, val size: Int, val rowStride: Float, val columnStride: Float) {
    fun target(from: Int, offset: Offset): Int {
        val last = size - 1
        val start = from.coerceIn(0, last)
        val row = (start / columns + (offset.y / rowStride).roundToInt()).coerceIn(0, last / columns)
        val col = (start % columns + (offset.x / columnStride).roundToInt()).coerceIn(0, columns - 1)
        return (row * columns + col).coerceIn(0, last)
    }
}
