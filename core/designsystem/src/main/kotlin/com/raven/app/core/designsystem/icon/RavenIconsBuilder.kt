package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Raven Precision Blade & Optical Geometry vector icon primitives.
 *
 * All icons in [RavenIcons] share a unified `24f x 24f` optical viewport (`2.5f..21.5f` safe zone),
 * refined `1.75f` primary stroke (`1.5f` fine detail, `2.0f` emphasized), monochrome `Color.Black`
 * ink for theme tinting, and lazy single-allocation caching.
 */
internal const val RAVEN_VIEWPORT: Float = 24f
internal const val RAVEN_STROKE: Float = 1.75f
internal const val RAVEN_STROKE_FINE: Float = 1.5f
internal const val RAVEN_STROKE_BOLD: Float = 2.0f

internal val RavenInk: SolidColor = SolidColor(Color.Black)

internal inline fun ravenIcon(
    name: String,
    autoMirror: Boolean = false,
    block: ImageVector.Builder.() -> Unit,
): ImageVector = ImageVector.Builder(
    name = "RavenIcons.$name",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = RAVEN_VIEWPORT,
    viewportHeight = RAVEN_VIEWPORT,
    autoMirror = autoMirror,
).apply(block).build()

internal inline fun ImageVector.Builder.strokePath(
    strokeWidth: Float = RAVEN_STROKE,
    strokeLineCap: StrokeCap = StrokeCap.Round,
    strokeLineJoin: StrokeJoin = StrokeJoin.Round,
    strokeLineMiter: Float = 4f,
    block: PathBuilder.() -> Unit,
) {
    path(
        fill = null,
        stroke = RavenInk,
        strokeLineWidth = strokeWidth,
        strokeLineCap = strokeLineCap,
        strokeLineJoin = strokeLineJoin,
        strokeLineMiter = strokeLineMiter,
        pathBuilder = block,
    )
}

internal inline fun ImageVector.Builder.fillPath(
    pathFillType: PathFillType = PathFillType.NonZero,
    block: PathBuilder.() -> Unit,
) {
    path(
        fill = RavenInk,
        stroke = null,
        pathFillType = pathFillType,
        pathBuilder = block,
    )
}

internal inline fun ImageVector.Builder.evenOddFillPath(
    block: PathBuilder.() -> Unit,
) {
    fillPath(pathFillType = PathFillType.EvenOdd, block = block)
}

internal fun PathBuilder.line(x1: Float, y1: Float, x2: Float, y2: Float) {
    moveTo(x1, y1)
    lineTo(x2, y2)
}

internal fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx + r, cy)
    arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, cx, cy + r)
    arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, cx - r, cy)
    arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, cx, cy - r)
    arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, cx + r, cy)
    close()
}

internal fun PathBuilder.roundRect(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    radius: Float,
) {
    val r = radius.coerceAtMost(minOf(right - left, bottom - top) / 2f)
    moveTo(left + r, top)
    lineTo(right - r, top)
    if (r > 0f) {
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, right, top + r)
    }
    lineTo(right, bottom - r)
    if (r > 0f) {
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, right - r, bottom)
    }
    lineTo(left + r, bottom)
    if (r > 0f) {
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, left, bottom - r)
    }
    lineTo(left, top + r)
    if (r > 0f) {
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, left + r, top)
    }
    close()
}

internal fun PathBuilder.bevelRect(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    bevel: Float = 1.6f,
) {
    moveTo(left + bevel, top)
    lineTo(right - bevel, top)
    lineTo(right, top + bevel)
    lineTo(right, bottom - bevel)
    lineTo(right - bevel, bottom)
    lineTo(left + bevel, bottom)
    lineTo(left, bottom - bevel)
    lineTo(left, top + bevel)
    close()
}

internal fun ImageVector.Builder.opticalDot(
    cx: Float,
    cy: Float,
    r: Float = 0.95f,
) {
    fillPath {
        circle(cx, cy, r)
    }
}
