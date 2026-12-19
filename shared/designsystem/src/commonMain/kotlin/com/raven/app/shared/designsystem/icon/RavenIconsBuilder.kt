package com.raven.app.shared.designsystem.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Unified optical geometry constants for all HarmonyOS-styled [RavenIcons]. */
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
    block: PathBuilder.() -> Unit,
) {
    path(
        fill = null,
        stroke = RavenInk,
        strokeLineWidth = strokeWidth,
        strokeLineCap = strokeLineCap,
        strokeLineJoin = strokeLineJoin,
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
    if (r > 0f) arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, right, top + r)
    lineTo(right, bottom - r)
    if (r > 0f) arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, right - r, bottom)
    lineTo(left + r, bottom)
    if (r > 0f) arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, left, bottom - r)
    lineTo(left, top + r)
    if (r > 0f) arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, left + r, top)
    close()
}

internal fun ImageVector.Builder.opticalDot(cx: Float, cy: Float, r: Float = 1.0f) {
    fillPath { circle(cx, cy, r) }
}
