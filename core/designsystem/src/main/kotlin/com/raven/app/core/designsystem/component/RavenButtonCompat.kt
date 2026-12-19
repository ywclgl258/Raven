package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenShapes

/** Visual variant for [RavenPrimaryButton]: `Crimson` brand CTA or high-contrast cinema `Cta`. */
enum class RavenPrimaryButtonVariant { Crimson, Cta }

/** Container emphasis for [RavenSecondaryButton]. */
enum class RavenSecondaryButtonVariant {
    Surface2,
    Surface1,
    CrimsonTint,
}

/** Text emphasis for [RavenTextButton] (`Accent` = CrimsonText, `Neutral` = InkSecondary, `Error` = Error). */
enum class RavenTextButtonTone {
    Accent,
    Neutral,
    Error,
}

/** Unified HarmonyOS secondary button delegating to [RavenButton]. */
@Composable
fun RavenSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    size: RavenButtonSize = RavenButtonSize.Medium,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    variant: RavenSecondaryButtonVariant = RavenSecondaryButtonVariant.Surface2,
    shape: Shape = RavenShapes.ButtonShape,
    contentPadding: PaddingValues? = null,
    maxLines: Int = 1,
    content: (@Composable RowScope.() -> Unit)? = null,
) {
    val (tone, surface) = mapSecondaryVariant(variant)
    RavenButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        emphasis = RavenButtonEmphasis.Medium,
        tone = tone,
        size = size,
        config = RavenButtonConfig(
            enabled = enabled,
            loading = loading,
            containerSurface = surface,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            shape = shape,
            contentPadding = contentPadding,
            maxLines = maxLines,
        ),
        content = content,
    )
}

private fun mapSecondaryVariant(variant: RavenSecondaryButtonVariant): Pair<RavenButtonTone, RavenContainerSurface> =
    when (variant) {
        RavenSecondaryButtonVariant.Surface1 -> RavenButtonTone.Neutral to RavenContainerSurface.Surface2
        RavenSecondaryButtonVariant.Surface2 -> RavenButtonTone.Neutral to RavenContainerSurface.Canvas
        RavenSecondaryButtonVariant.CrimsonTint -> RavenButtonTone.Brand to RavenContainerSurface.Canvas
    }

/** Unified HarmonyOS low-emphasis text button delegating to [RavenButton]. */
@Composable
fun RavenTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    accent: Boolean = true,
    size: RavenButtonSize = RavenButtonSize.Medium,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    tone: RavenTextButtonTone = if (accent) RavenTextButtonTone.Accent else RavenTextButtonTone.Neutral,
    contentPadding: PaddingValues? = null,
    maxLines: Int = 1,
    content: (@Composable RowScope.() -> Unit)? = null,
) {
    RavenButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        emphasis = RavenButtonEmphasis.Low,
        tone = mapTextButtonTone(tone),
        size = size,
        config = RavenButtonConfig(
            enabled = enabled,
            loading = loading,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            contentPadding = contentPadding,
            maxLines = maxLines,
        ),
        content = content,
    )
}

private fun mapTextButtonTone(tone: RavenTextButtonTone): RavenButtonTone = when (tone) {
    RavenTextButtonTone.Accent -> RavenButtonTone.Brand
    RavenTextButtonTone.Error -> RavenButtonTone.Danger
    RavenTextButtonTone.Neutral -> RavenButtonTone.Neutral
}

/**
 * Unified HarmonyOS destructive button delegating to [RavenButton]. Defaults [leadingIcon] to
 * [RavenIcons.Outlined.DeleteOutline] for colorblind shape redundancy.
 */
@Composable
fun RavenDangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    outlined: Boolean = false,
    size: RavenButtonSize = RavenButtonSize.Medium,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    contentPadding: PaddingValues? = null,
    maxLines: Int = 1,
) {
    RavenButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        emphasis = if (outlined) RavenButtonEmphasis.Medium else RavenButtonEmphasis.High,
        tone = RavenButtonTone.Danger,
        size = size,
        config = RavenButtonConfig(
            enabled = enabled,
            loading = loading,
            leadingIcon = leadingIcon ?: RavenIcons.Outlined.DeleteOutline,
            trailingIcon = trailingIcon,
            contentPadding = contentPadding,
            maxLines = maxLines,
        ),
    )
}

/** v4.0 Liquid Glass button: `Glass` (transparent monochrome) or `GlassProminent` (high contrast / Crimson). */
@Composable
fun RavenGlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: RavenGlassButtonStyle = RavenGlassButtonStyle.Glass,
    tone: RavenButtonTone = RavenButtonTone.Neutral,
    size: RavenButtonSize = RavenButtonSize.Medium,
    enabled: Boolean = true,
    loading: Boolean = false,
    loadingText: String? = null,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    shape: Shape = RavenShapes.ButtonShape,
    contentPadding: PaddingValues? = null,
    maxLines: Int = 1,
) {
    RavenButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        emphasis = if (style == RavenGlassButtonStyle.GlassProminent) {
            RavenButtonEmphasis.High
        } else {
            RavenButtonEmphasis.Low
        },
        tone = tone,
        size = size,
        config = RavenButtonConfig(
            enabled = enabled,
            loading = loading,
            loadingText = loadingText,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            shape = shape,
            contentPadding = contentPadding,
            maxLines = maxLines,
            glassStyle = style,
        ),
    )
}

/**
 * HarmonyOS button group layout helper enforcing consistent geometry across sheets and dialogs:
 * - 1 button: single full-width button capped at `448dp`.
 * - 2 buttons: equal-width horizontal row with `12dp` gap (stacks at `fontScale >= 1.5f` or `< 300dp`).
 * - 3+ buttons: vertical stack with `12dp` gap, each capped at `448dp`.
 */
@Composable
fun RavenButtonRow(
    buttons: List<@Composable (Modifier) -> Unit>,
    modifier: Modifier = Modifier,
) {
    when (buttons.size) {
        0 -> Unit
        1 -> Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            buttons[0](Modifier.widthIn(max = RavenLayout.ButtonMaxWidth).fillMaxWidth())
        }
        2 -> RavenTwoButtonRow(buttons[0], buttons[1], modifier)
        else -> Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(RavenLayout.ButtonRowSpacing),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            buttons.forEach { it(Modifier.widthIn(max = RavenLayout.ButtonMaxWidth).fillMaxWidth()) }
        }
    }
}

@Composable
private fun RavenTwoButtonRow(
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
    modifier: Modifier,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val capped = Modifier.widthIn(max = RavenLayout.ButtonMaxWidth).fillMaxWidth()
        if (fontScale >= 1.5f || maxWidth < 300.dp) {
            Column(
                modifier = capped,
                verticalArrangement = Arrangement.spacedBy(RavenLayout.ButtonRowSpacing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                second(Modifier.fillMaxWidth())
                first(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                modifier = capped,
                horizontalArrangement = Arrangement.spacedBy(RavenLayout.ButtonRowSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                first(Modifier.weight(1f))
                second(Modifier.weight(1f))
            }
        }
    }
}

/** Convenience 1- or 2-button overload for [RavenButtonRow]: renders `[secondary | primary]`. */
@Composable
fun RavenButtonRow(
    primary: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    secondary: (@Composable (Modifier) -> Unit)? = null,
) {
    val items = if (secondary != null) listOf(secondary, primary) else listOf(primary)
    RavenButtonRow(buttons = items, modifier = modifier)
}
