package com.raven.app.shared.designsystem.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * HarmonyOS v5.0 corner geometry ladder (`4 / 8 / 16 / 20 / 32 dp`).
 * 4dp–16dp scrolling items use [RoundedCornerShape] for low-cost clipping;
 * 20dp+ buttons, capsules, dialogs, and sheets use G2 continuous curvature paths.
 */
object RavenShapes {
    val MicroRadius: Dp = 4.dp
    val BadgeRadius: Dp = 4.dp
    val SmallRadius: Dp = 8.dp
    val CardRadius: Dp = 16.dp
    val ControlRadius: Dp = 20.dp
    val ButtonRadius: Dp = 20.dp
    val DialogRadius: Dp = 32.dp
    val SheetRadius: Dp = 32.dp

    val MicroShape: CornerBasedShape = RoundedCornerShape(MicroRadius)
    val BadgeShape: CornerBasedShape = RoundedCornerShape(BadgeRadius)
    val SmallShape: CornerBasedShape = RoundedCornerShape(SmallRadius)
    val CardShape: CornerBasedShape = RoundedCornerShape(CardRadius)
    val ControlShape: CornerBasedShape = RoundedCornerShape(ControlRadius)
    val ButtonShape: CornerBasedShape = RavenContinuousRoundedShape(ButtonRadius)
    val DialogShape: CornerBasedShape = RavenContinuousRoundedShape(DialogRadius)
    val SheetShape: CornerBasedShape = RavenContinuousRoundedShape(topStart = SheetRadius, topEnd = SheetRadius)
    val CapsuleShape: CornerBasedShape = RavenContinuousCapsuleShape
    val PillShape: RoundedCornerShape = CircleShape

    val MaterialShapes: Shapes = Shapes(
        extraSmall = BadgeShape,
        small = ControlShape,
        medium = CardShape,
        large = DialogShape,
        extraLarge = SheetShape,
    )

    fun resolveMicroCornerRadius(heightDp: Dp): Dp =
        com.raven.app.shared.designsystem.theme.resolveMicroCornerRadius(heightDp)

    fun resolveConcentricCornerRadius(outerRadius: Dp, padding: Dp): Dp? =
        com.raven.app.shared.designsystem.theme.resolveConcentricCornerRadius(outerRadius, padding)
}

/** Resolves a discrete micro-layer corner radius from a compact element height. */
fun resolveMicroCornerRadius(heightDp: Dp): Dp {
    if (!heightDp.value.isFinite()) return RavenShapes.MicroRadius
    val raw = (heightDp.value * 0.33f).coerceIn(RavenShapes.MicroRadius.value, RavenShapes.SmallRadius.value)
    return when {
        raw < 5f -> RavenShapes.MicroRadius
        raw <= 7f -> RavenShapes.BadgeRadius
        else -> RavenShapes.SmallRadius
    }
}

/** Soft concentric corner rule: `max(4dp, outerRadius - padding)` when `0 <= padding < outerRadius`. */
fun resolveConcentricCornerRadius(outerRadius: Dp, padding: Dp): Dp? {
    if (!outerRadius.value.isFinite() || !padding.value.isFinite()) return null
    if (padding < 0.dp || padding >= outerRadius) return null
    return (outerRadius - padding).coerceAtLeast(RavenShapes.MicroRadius)
}
