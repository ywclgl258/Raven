package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * HarmonyOS Design v5.0 G2 continuous-curvature corner geometry (`4dp` micro -> `8dp` small ->
 * `16dp` cards -> `20dp` buttons/controls -> `32dp` sheets/dialogs) shared across all Raven surfaces.
 */
object RavenShapes {
    // HarmonyOS 圆角参数: 4 / 8 / 16 / 20 / 32 vp (controls inherit the 20vp large radius).
    val MicroRadius: Dp = 4.dp
    val BadgeRadius: Dp = 4.dp
    val SmallRadius: Dp = 8.dp
    val ControlRadius: Dp = 20.dp
    val CardRadius: Dp = 16.dp
    val ButtonRadius: Dp = 20.dp
    val DialogRadius: Dp = 32.dp
    val SheetRadius: Dp = 32.dp

    // 4dp..16dp high-density scrolling items keep Outline.Rounded for zero-cost HWUI RenderNode clipping;
    // 20dp+ buttons, capsules, dialogs, sheets, and floating docks use G2 curvature-continuous paths.
    val MicroShape: CornerBasedShape = RoundedCornerShape(MicroRadius)
    val BadgeShape: CornerBasedShape = RoundedCornerShape(BadgeRadius)
    val SmallShape: CornerBasedShape = RoundedCornerShape(SmallRadius)
    val ControlShape: CornerBasedShape = RoundedCornerShape(ControlRadius)
    val CardShape: CornerBasedShape = RoundedCornerShape(CardRadius)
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
        com.raven.app.core.designsystem.theme.resolveMicroCornerRadius(heightDp)

    fun resolveConcentricCornerRadius(outerRadius: Dp, padding: Dp): Dp? =
        com.raven.app.core.designsystem.theme.resolveConcentricCornerRadius(outerRadius, padding)
}

/**
 * Resolves a discrete micro-layer corner radius (`Micro 4dp` / `Badge 6dp` / `Small 8dp`)
 * from a compact element's height (`clamp(h * 0.33, 4dp, 8dp)`).
 */
fun resolveMicroCornerRadius(heightDp: Dp): Dp {
    if (!heightDp.value.isFinite()) return RavenShapes.MicroRadius
    val raw = (heightDp.value * 0.33f).coerceIn(RavenShapes.MicroRadius.value, RavenShapes.SmallRadius.value)
    return when {
        raw < 5f -> RavenShapes.MicroRadius
        raw <= 7f -> RavenShapes.BadgeRadius
        else -> RavenShapes.SmallRadius
    }
}

/**
 * Soft concentric corner rule: returns `outerRadius - padding` when `0 <= padding < outerRadius`,
 * or `null` when `padding >= outerRadius` (rule does not apply).
 */
fun resolveConcentricCornerRadius(outerRadius: Dp, padding: Dp): Dp? {
    if (!outerRadius.value.isFinite() || !padding.value.isFinite()) return null
    if (padding < 0.dp || padding >= outerRadius) return null
    return (outerRadius - padding).coerceAtLeast(0.dp)
}
