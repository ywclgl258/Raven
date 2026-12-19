package com.raven.app.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

enum class RavenScrollEdge { Top, Bottom }

private class ScrollEdgeBrushCache {
    var heightPx: Float = -1f
    var edgePx: Float = 0f
    var topPx: Float = 0f
    var brush: Brush? = null
}

/** v4.0 five-stop eased fade mask where scrolling content meets floating glass chrome (zero per-frame alloc). */
@Composable
fun Modifier.ravenScrollEdgeMask(
    edge: RavenScrollEdge,
    heightDp: Float = 24f,
    tint: Color = LocalRavenColors.current.canvas,
    reduceTransparency: Boolean = LocalReduceTransparency.current,
): Modifier {
    if (heightDp <= 0f || reduceTransparency) return this
    val palette = remember(edge, tint) {
        if (edge == RavenScrollEdge.Top) {
            listOf(
                tint.copy(alpha = 0.92f),
                tint.copy(alpha = 0.68f),
                tint.copy(alpha = 0.34f),
                tint.copy(alpha = 0.10f),
                tint.copy(alpha = 0f),
            )
        } else {
            listOf(
                tint.copy(alpha = 0f),
                tint.copy(alpha = 0.12f),
                tint.copy(alpha = 0.38f),
                tint.copy(alpha = 0.72f),
                tint.copy(alpha = 0.94f),
            )
        }
    }
    val cache = remember(edge, tint, heightDp) { ScrollEdgeBrushCache() }
    return this.drawBehind {
        if (size.height != cache.heightPx) {
            cache.heightPx = size.height
            val edgePx = (heightDp.coerceAtLeast(0f) * density).coerceAtMost(size.height)
            cache.edgePx = edgePx
            if (edgePx > 0f) {
                val top = if (edge == RavenScrollEdge.Top) 0f else size.height - edgePx
                cache.topPx = top
                cache.brush = RavenEasedGradient.vertical(palette, startY = top, endY = top + edgePx)
            } else {
                cache.brush = null
            }
        }
        val brush = cache.brush ?: return@drawBehind
        drawRect(brush = brush, topLeft = Offset(0f, cache.topPx), size = Size(size.width, cache.edgePx))
    }
}
