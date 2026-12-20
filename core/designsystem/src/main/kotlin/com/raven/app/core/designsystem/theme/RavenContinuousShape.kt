package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * Hardware-accelerated rounded-rectangle & capsule shape backed by analytical [Outline.Rounded]
 * so Android HWUI `RenderNode` outline clipping and Skia Vulkan SDF `GrRRectOp` execute with zero
 * `clipPath` MSAA promotion and zero CPU `SW Path Mask` rasterization at 120Hz.
 */
@Immutable
class RavenContinuousRoundedShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        if (size.width <= 0f || size.height <= 0f) return Outline.Rectangle(size.toRect())
        if (topStart + topEnd + bottomEnd + bottomStart <= 0f) return Outline.Rectangle(size.toRect())

        val maxR = min(size.width, size.height) * 0.5f
        val isLtr = layoutDirection == LayoutDirection.Ltr
        val tl = (if (isLtr) topStart else topEnd).coerceIn(0f, maxR)
        val tr = (if (isLtr) topEnd else topStart).coerceIn(0f, maxR)
        val br = (if (isLtr) bottomEnd else bottomStart).coerceIn(0f, maxR)
        val bl = (if (isLtr) bottomStart else bottomEnd).coerceIn(0f, maxR)

        return Outline.Rounded(
            RoundRect(
                rect = size.toRect(),
                topLeft = CornerRadius(tl, tl),
                topRight = CornerRadius(tr, tr),
                bottomRight = CornerRadius(br, br),
                bottomLeft = CornerRadius(bl, bl),
            ),
        )
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ): RavenContinuousRoundedShape = RavenContinuousRoundedShape(topStart, topEnd, bottomEnd, bottomStart)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RavenContinuousRoundedShape) return false
        return topStart == other.topStart && topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd && bottomStart == other.bottomStart
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        return result
    }
}

@Stable
fun RavenContinuousRoundedShape(radius: Dp): RavenContinuousRoundedShape {
    val corner = CornerSize(radius)
    return RavenContinuousRoundedShape(corner, corner, corner, corner)
}

@Stable
fun RavenContinuousRoundedShape(
    topStart: Dp = 0.dp,
    topEnd: Dp = 0.dp,
    bottomEnd: Dp = 0.dp,
    bottomStart: Dp = 0.dp,
): RavenContinuousRoundedShape = RavenContinuousRoundedShape(
    topStart = CornerSize(topStart),
    topEnd = CornerSize(topEnd),
    bottomEnd = CornerSize(bottomEnd),
    bottomStart = CornerSize(bottomStart),
)

@Stable
val RavenContinuousCapsuleShape: RavenContinuousRoundedShape =
    RavenContinuousRoundedShape(CornerSize(50), CornerSize(50), CornerSize(50), CornerSize(50))
