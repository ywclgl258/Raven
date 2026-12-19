package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes

/**
 * Unified HarmonyOS button size tiers (`Small = 40dp`, `Medium = 48dp` default, `Large = 52dp`).
 * Touch targets are always guaranteed to be `>= 48dp` via [ravenButtonTouchGuard].
 */
enum class RavenButtonSize(
    val minHeight: Dp,
    val horizontalPadding: Dp,
    val verticalPadding: Dp,
    val iconSize: Dp,
) {
    Small(minHeight = 40.dp, horizontalPadding = 16.dp, verticalPadding = 8.dp, iconSize = 16.dp),
    Medium(minHeight = 48.dp, horizontalPadding = 20.dp, verticalPadding = 12.dp, iconSize = 18.dp),
    Large(minHeight = 52.dp, horizontalPadding = 24.dp, verticalPadding = 14.dp, iconSize = 20.dp),
}

/** v4.0 Liquid Glass button styles for Functional Layer chrome. */
enum class RavenGlassButtonStyle { Glass, GlassProminent }

/** Visual prominence axis for [RavenButton]. */
enum class RavenButtonEmphasis { High, Medium, Low }

/** Hard budget of high-emphasis actions (High / GlassProminent) per screen or sheet (DESIGN_SYSTEM 6.1). */
const val RAVEN_HIGH_EMPHASIS_ACTION_BUDGET: Int = 2

/** Semantic color tone axis for [RavenButton]. */
enum class RavenButtonTone { Brand, Neutral, Inverse, Danger }

/** Surrounding container surface used to derive [RavenButtonEmphasis.Medium] + [RavenButtonTone.Neutral] fills. */
enum class RavenContainerSurface { Canvas, Surface1, Surface2, Surface3 }

/** Resolved container fill and optional border for a medium-emphasis neutral button. */
@Immutable
data class RavenMediumNeutralContainer(
    val containerColor: Color,
    val borderColor: Color?,
)

/** Derives fill + `controlStroke` border for `Medium + Neutral` buttons (`Surface2` on Canvas/Surface1/Surface3, `Surface1` on Surface2). */
fun resolveMediumNeutralContainer(
    surface: RavenContainerSurface,
    colors: RavenExtendedColors,
): RavenMediumNeutralContainer = when (surface) {
    RavenContainerSurface.Surface2 ->
        RavenMediumNeutralContainer(containerColor = colors.surface1, borderColor = colors.controlStroke)
    RavenContainerSurface.Canvas, RavenContainerSurface.Surface1, RavenContainerSurface.Surface3 ->
        RavenMediumNeutralContainer(containerColor = colors.surface2, borderColor = colors.controlStroke)
}

/** Resolved color palette for a single [RavenButton] emphasis × tone slot. */
@Immutable
data class RavenButtonPalette(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color?,
    val hoverContainerColor: Color,
    val disabledContainerColor: Color,
    val disabledContentColor: Color,
    val fontWeight: FontWeight,
)

/** Optional behavioral and layout configuration for [RavenButton]. */
@Immutable
data class RavenButtonConfig(
    val enabled: Boolean = true,
    val loading: Boolean = false,
    val selected: Boolean? = null,
    val containerSurface: RavenContainerSurface = RavenContainerSurface.Canvas,
    val leadingIcon: ImageVector? = null,
    val trailingIcon: ImageVector? = null,
    val shape: Shape = RavenShapes.CapsuleShape,
    val contentPadding: PaddingValues? = null,
    val maxLines: Int = 1,
    val onCancelLoading: (() -> Unit)? = null,
    /** v4.0 Liquid Glass button style; null keeps the standard 2-axis material button. */
    val glassStyle: RavenGlassButtonStyle? = null,
    /** Present-progressive label shown while [loading] (e.g. "保存" -> "保存中…"). */
    val loadingText: String? = null,
)

private const val FOCUS_CONTAINER_LIFT_ALPHA: Float = 0.06f

internal fun resolveRavenButtonResolvedPalette(
    emphasis: RavenButtonEmphasis,
    tone: RavenButtonTone,
    config: RavenButtonConfig,
    colors: RavenExtendedColors,
): RavenButtonPalette {
    val base = resolveRavenButtonPalette(emphasis, tone, config.containerSurface, colors)
    val glass = config.glassStyle?.let { style ->
        when (style) {
            RavenGlassButtonStyle.Glass -> base.copy(
                containerColor = colors.surface3.copy(alpha = 0.42f),
                contentColor = if (tone == RavenButtonTone.Danger) colors.error else colors.inkPrimary,
                borderColor = colors.lightRimTop,
                hoverContainerColor = colors.surface3.copy(alpha = 0.58f),
            )
            RavenGlassButtonStyle.GlassProminent -> base.copy(
                borderColor = colors.lightRimTop,
            )
        }
    }
    return applySelectedToggleStyling(glass ?: base, emphasis, config.selected, colors)
}

internal fun liftContainerBy6Percent(base: Color, liftTint: Color): Color =
    if (base == Color.Transparent) {
        liftTint.copy(alpha = FOCUS_CONTAINER_LIFT_ALPHA)
    } else {
        liftTint.copy(alpha = FOCUS_CONTAINER_LIFT_ALPHA).compositeOver(base)
    }

/**
 * Resolves the Raven Design System v3.1 2-axis button palette (`emphasis × tone`):
 *
 * Valid combinations:
 * - `High + Brand`: filled `crimsonFill` + `onCrimsonFill` (>= 4.5:1 AA)
 * - `High + Inverse`: high-contrast cinema CTA `primaryCtaContainer` + `primaryCtaInk`
 * - `High + Danger`: filled destructive `errorFill` + `onErrorFill` (>= 4.5:1 AA)
 * - `Medium + Brand`: crimson-tinted surface + `crimsonText` + subtle crimson border
 * - `Medium + Neutral`: surface-derived via [resolveMediumNeutralContainer] + `inkPrimary` + `controlStroke`
 * - `Medium + Danger`: surface-derived container + `error` ink + error border
 * - `Low + Brand`: transparent + `crimsonText`
 * - `Low + Neutral`: transparent + `inkSecondary`
 * - `Low + Danger`: transparent + `error`
 *
 * Undefined slots mapped safely to nearest valid fallback:
 * - `High + Neutral` -> falls back to `Medium + Neutral`
 * - `Medium + Inverse` -> falls back to `Medium + Neutral`
 * - `Low + Inverse` -> falls back to `Low + Neutral`
 */
fun resolveRavenButtonPalette(
    emphasis: RavenButtonEmphasis,
    tone: RavenButtonTone,
    containerSurface: RavenContainerSurface = RavenContainerSurface.Canvas,
    colors: RavenExtendedColors,
): RavenButtonPalette = when (emphasis) {
    RavenButtonEmphasis.High -> resolveHighButtonPalette(tone, containerSurface, colors)
    RavenButtonEmphasis.Medium -> resolveMediumButtonPalette(tone, containerSurface, colors)
    RavenButtonEmphasis.Low -> resolveLowButtonPalette(tone, colors)
}

private fun resolveHighButtonPalette(
    tone: RavenButtonTone,
    containerSurface: RavenContainerSurface,
    colors: RavenExtendedColors,
): RavenButtonPalette = when (tone) {
    RavenButtonTone.Brand -> RavenButtonPalette(
        containerColor = colors.crimsonFill,
        contentColor = colors.onCrimsonFill,
        borderColor = null,
        hoverContainerColor = liftContainerBy6Percent(colors.crimsonFill, colors.onCrimsonFill),
        disabledContainerColor = colors.surface2,
        disabledContentColor = colors.inkQuaternary,
        fontWeight = FontWeight.SemiBold,
    )
    RavenButtonTone.Inverse -> RavenButtonPalette(
        containerColor = colors.primaryCtaContainer,
        contentColor = colors.primaryCtaInk,
        borderColor = null,
        hoverContainerColor = liftContainerBy6Percent(colors.primaryCtaContainer, colors.primaryCtaInk),
        disabledContainerColor = colors.surface2,
        disabledContentColor = colors.inkQuaternary,
        fontWeight = FontWeight.SemiBold,
    )
    RavenButtonTone.Danger -> RavenButtonPalette(
        containerColor = colors.errorFill,
        contentColor = colors.onErrorFill,
        borderColor = null,
        hoverContainerColor = liftContainerBy6Percent(colors.errorFill, colors.onErrorFill),
        disabledContainerColor = colors.surface2,
        disabledContentColor = colors.inkQuaternary,
        fontWeight = FontWeight.SemiBold,
    )
    RavenButtonTone.Neutral -> resolveMediumButtonPalette(RavenButtonTone.Neutral, containerSurface, colors)
}

private fun resolveMediumButtonPalette(
    tone: RavenButtonTone,
    containerSurface: RavenContainerSurface,
    colors: RavenExtendedColors,
): RavenButtonPalette = when (tone) {
    RavenButtonTone.Brand -> RavenButtonPalette(
        containerColor = colors.crimson.copy(alpha = 0.12f),
        contentColor = colors.crimsonText,
        borderColor = colors.crimson.copy(alpha = 0.45f),
        hoverContainerColor = colors.crimson.copy(alpha = 0.18f),
        disabledContainerColor = colors.surface1,
        disabledContentColor = colors.inkQuaternary,
        fontWeight = FontWeight.Medium,
    )
    RavenButtonTone.Danger -> {
        val c = resolveMediumNeutralContainer(containerSurface, colors)
        RavenButtonPalette(
            containerColor = c.containerColor,
            contentColor = colors.error,
            borderColor = colors.error.copy(alpha = 0.48f),
            hoverContainerColor = colors.error.copy(alpha = 0.14f).compositeOver(c.containerColor),
            disabledContainerColor = colors.surface1,
            disabledContentColor = colors.inkQuaternary,
            fontWeight = FontWeight.SemiBold,
        )
    }
    RavenButtonTone.Neutral, RavenButtonTone.Inverse -> {
        val c = resolveMediumNeutralContainer(containerSurface, colors)
        RavenButtonPalette(
            containerColor = c.containerColor,
            contentColor = colors.inkPrimary,
            borderColor = c.borderColor,
            hoverContainerColor = liftContainerBy6Percent(c.containerColor, colors.inkPrimary),
            disabledContainerColor = colors.surface1,
            disabledContentColor = colors.inkQuaternary,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun resolveLowButtonPalette(tone: RavenButtonTone, colors: RavenExtendedColors): RavenButtonPalette {
    val content = when (tone) {
        RavenButtonTone.Brand -> colors.crimsonText
        RavenButtonTone.Danger -> colors.error
        RavenButtonTone.Neutral, RavenButtonTone.Inverse -> colors.inkSecondary
    }
    val hover = if (tone == RavenButtonTone.Danger) {
        colors.error.copy(alpha = 0.08f)
    } else {
        liftContainerBy6Percent(Color.Transparent, colors.inkPrimary)
    }
    return RavenButtonPalette(
        containerColor = Color.Transparent,
        contentColor = content,
        borderColor = null,
        hoverContainerColor = hover,
        disabledContainerColor = Color.Transparent,
        disabledContentColor = colors.inkQuaternary,
        fontWeight = FontWeight.SemiBold,
    )
}

internal fun applySelectedToggleStyling(
    palette: RavenButtonPalette,
    emphasis: RavenButtonEmphasis,
    selected: Boolean?,
    colors: RavenExtendedColors,
): RavenButtonPalette {
    if (selected != true) return palette
    return when (emphasis) {
        RavenButtonEmphasis.Low -> palette.copy(
            containerColor = colors.crimson.copy(alpha = 0.14f),
            contentColor = colors.crimsonText,
            borderColor = colors.crimson.copy(alpha = 0.45f),
            hoverContainerColor = colors.crimson.copy(alpha = 0.20f),
        )
        RavenButtonEmphasis.Medium -> palette.copy(
            containerColor = colors.surface3,
            contentColor = colors.inkPrimary,
            borderColor = colors.crimson,
            hoverContainerColor = liftContainerBy6Percent(colors.surface3, colors.inkPrimary),
        )
        RavenButtonEmphasis.High -> palette.copy(borderColor = colors.crimson)
    }
}
