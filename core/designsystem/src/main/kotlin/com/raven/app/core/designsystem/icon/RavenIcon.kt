package com.raven.app.core.designsystem.icon

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Caliber B optical stroke tiers (absolute rendered dp stroke weight across icon size buckets):
 * - [BOLD]: `2.0dp` for `>= 22dp` (e.g., 24dp navigation & primary toolbar icons).
 * - [NORMAL]: `1.75dp` for `15..21dp` (e.g., 20/18/16dp row & button icons).
 * - [FINE]: `1.5dp` for `<= 14dp` (e.g., 14/12dp badge & inline metadata icons).
 */
enum class RavenIconStrokeTier(val targetStrokeDp: Float) {
    BOLD(2.0f),
    NORMAL(1.75f),
    FINE(1.5f),
}

private const val OPTICAL_ICON_CACHE_MAX_ENTRIES: Int = 512

private val opticalIconCache = ConcurrentHashMap<String, ImageVector>()

/** Resolves the Caliber B optical stroke tier for a rendered icon [sizeDp]. */
fun resolveIconStrokeTier(sizeDp: Dp): RavenIconStrokeTier = when {
    sizeDp.value >= 22f -> RavenIconStrokeTier.BOLD
    sizeDp.value >= 15f -> RavenIconStrokeTier.NORMAL
    else -> RavenIconStrokeTier.FINE
}

/**
 * Computes the `24f × 24f` viewport stroke width needed so an icon rendered at [sizeDp] achieves
 * its Caliber B target physical stroke thickness in dp:
 * - `24dp -> 2.0f`, `20dp -> 2.1f`, `18dp -> 2.333f`, `16dp -> 2.625f`, `14dp -> 2.571f`, `12dp -> 3.0f`.
 */
fun resolveCaliberBViewportStrokeWidth(sizeDp: Dp): Float {
    val tier = resolveIconStrokeTier(sizeDp)
    return tier.targetStrokeDp * (RAVEN_VIEWPORT / sizeDp.value.coerceAtLeast(12f))
}

internal fun opticalIconCacheKey(name: String, sizeDp: Dp): String {
    val tier = resolveIconStrokeTier(sizeDp)
    return "$name@${tier.name}@${sizeDp.value.roundToInt()}"
}

/**
 * Returns a cached copy of this [ImageVector] whose stroked paths are optically compensated for
 * [sizeDp] under Caliber B while filled paths remain untouched.
 */
fun ImageVector.withOpticalStroke(sizeDp: Dp): ImageVector {
    val key = opticalIconCacheKey(name.ifEmpty { hashCode().toString() }, sizeDp)
    opticalIconCache[key]?.let { return it }

    val scaleFactor = resolveCaliberBViewportStrokeWidth(sizeDp) / RAVEN_STROKE
    val built = ImageVector.Builder(
        name = name,
        defaultWidth = defaultWidth,
        defaultHeight = defaultHeight,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        tintColor = tintColor,
        tintBlendMode = tintBlendMode,
        autoMirror = autoMirror,
    ).apply {
        for (i in 0 until root.size) {
            copyVectorNode(root[i], scaleFactor)
        }
    }.build()

    if (opticalIconCache.size >= OPTICAL_ICON_CACHE_MAX_ENTRIES) {
        opticalIconCache.clear()
    }
    return opticalIconCache.putIfAbsent(key, built) ?: built
}

private fun ImageVector.Builder.copyVectorNode(node: VectorNode, scaleFactor: Float) {
    when (node) {
        is VectorGroup -> {
            addGroup(
                name = node.name,
                rotate = node.rotation,
                pivotX = node.pivotX,
                pivotY = node.pivotY,
                scaleX = node.scaleX,
                scaleY = node.scaleY,
                translationX = node.translationX,
                translationY = node.translationY,
                clipPathData = node.clipPathData,
            )
            for (i in 0 until node.size) {
                copyVectorNode(node[i], scaleFactor)
            }
            clearGroup()
        }
        is VectorPath -> {
            val adjustedStroke = if (node.stroke != null && node.strokeLineWidth > 0f) {
                node.strokeLineWidth * scaleFactor
            } else {
                node.strokeLineWidth
            }
            addPath(
                pathData = node.pathData,
                pathFillType = node.pathFillType,
                name = node.name,
                fill = node.fill,
                fillAlpha = node.fillAlpha,
                stroke = node.stroke,
                strokeAlpha = node.strokeAlpha,
                strokeLineWidth = adjustedStroke,
                strokeLineCap = node.strokeLineCap,
                strokeLineJoin = node.strokeLineJoin,
                strokeLineMiter = node.strokeLineMiter,
                trimPathStart = node.trimPathStart,
                trimPathEnd = node.trimPathEnd,
                trimPathOffset = node.trimPathOffset,
            )
        }
    }
}

/** v4.0 asymmetric icon optical-centering offsets (in 24f viewport units) keyed by icon style name. */
fun resolveIconOpticalOffset(name: String): Pair<Float, Float> = when {
    name.contains("PlayArrow", ignoreCase = true) -> 1.0f to 0f
    name.contains("Download", ignoreCase = true) -> 0f to 0.25f
    name.contains("Share", ignoreCase = true) -> 0.25f to 0f
    name.contains("Send", ignoreCase = true) -> 0.35f to 0f
    name.contains("Search", ignoreCase = true) -> 0.25f to 0.1f
    else -> 0f to 0f
}

/**
 * Renders a [RavenIcons] vector with Caliber B optical stroke compensation for [size].
 */
@Composable
fun RavenIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = LocalContentColor.current,
) {
    val opticallyScaled = remember(imageVector, size) { imageVector.withOpticalStroke(size) }
    val offset = remember(imageVector) { resolveIconOpticalOffset(imageVector.name) }
    val offsetModifier = if (offset.first != 0f || offset.second != 0f) {
        Modifier.graphicsLayer {
            translationX = offset.first * size.toPx() / RAVEN_VIEWPORT
            translationY = offset.second * size.toPx() / RAVEN_VIEWPORT
        }
    } else {
        Modifier
    }
    Icon(
        imageVector = opticallyScaled,
        contentDescription = contentDescription,
        modifier = modifier.then(offsetModifier).size(size),
        tint = tint,
    )
}
