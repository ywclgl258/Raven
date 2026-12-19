package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenContinuousRoundedShape
import com.raven.app.core.designsystem.theme.RavenElevationLevel
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.ravenElevation

private val SnackbarShape = RavenContinuousRoundedShape(16.dp)

/**
 * Semantic tone for [RavenSnackbar] driving the 3dp left semantic bar and prefix icon.
 */
enum class RavenSnackbarTone {
    NEUTRAL,
    SUCCESS,
    WARNING,
    ERROR,
}

private val SnackbarToneIcons: Map<RavenSnackbarTone, () -> ImageVector> = mapOf(
    RavenSnackbarTone.NEUTRAL to { RavenIcons.Outlined.Info },
    RavenSnackbarTone.SUCCESS to { RavenIcons.Outlined.CheckCircle },
    RavenSnackbarTone.WARNING to { RavenIcons.Outlined.WarningAmber },
    RavenSnackbarTone.ERROR to { RavenIcons.Outlined.ErrorOutline },
)

private const val SNACKBAR_BASE_DURATION_MS = 2_500L
private const val SNACKBAR_PER_CHAR_MS = 250L
private const val SNACKBAR_MAX_SHORT_DURATION_MS = 5_000L
private const val SNACKBAR_ACTION_OR_ERROR_MS = 6_000L
private const val SNACKBAR_MIN_CHAR_THRESHOLD = 4

/**
 * Computes WCAG-friendly snackbar display duration in milliseconds:
 * - Error or actionable messages stay for `6000ms`.
 * - Short informational messages scale from `2500ms` (+`250ms` per char over 4), capped at `5000ms`.
 * - Multiplies duration by `1.5x` when TalkBack / touch exploration is enabled.
 */
fun resolveSnackbarDurationMs(
    message: String,
    hasAction: Boolean,
    isError: Boolean,
    touchExplorationEnabled: Boolean = false,
): Long {
    val base = if (isError || hasAction) {
        SNACKBAR_ACTION_OR_ERROR_MS
    } else {
        val extraChars = (message.length - SNACKBAR_MIN_CHAR_THRESHOLD).coerceAtLeast(0)
        (SNACKBAR_BASE_DURATION_MS + extraChars * SNACKBAR_PER_CHAR_MS).coerceAtMost(SNACKBAR_MAX_SHORT_DURATION_MS)
    }
    return if (touchExplorationEnabled) (base * 3L) / 2L else base
}

@Immutable
internal data class RavenSnackbarColors(
    val container: Color,
    val border: Color,
    val messageInk: Color,
    val dismissIconTint: Color,
    val accent: Color,
)

internal fun resolveRavenSnackbarColors(
    colors: RavenExtendedColors,
    reduceTransparency: Boolean,
    tone: RavenSnackbarTone = RavenSnackbarTone.NEUTRAL,
): RavenSnackbarColors {
    val accent = when (tone) {
        RavenSnackbarTone.NEUTRAL -> colors.inkSecondary
        RavenSnackbarTone.SUCCESS -> colors.success
        RavenSnackbarTone.WARNING -> colors.warning
        RavenSnackbarTone.ERROR -> colors.error
    }
    return RavenSnackbarColors(
        container = colors.surface2,
        border = if (reduceTransparency) colors.outlineSubtle else colors.hairline,
        messageInk = colors.inkPrimary,
        dismissIconTint = colors.inkSecondary,
        accent = accent,
    )
}

internal fun resolveSnackbarToneIcon(tone: RavenSnackbarTone): ImageVector =
    SnackbarToneIcons.getValue(tone)()

/** Ambient bottom clearance (e.g. floating audio mini-bar height) respected by [RavenSnackbarHost]. */
val LocalRavenSnackbarBottomClearance = compositionLocalOf { 0.dp }

/**
 * Unified HarmonyOS Dark snackbar host for `:app` and `:feature:*` screens, replacing bare Material 3
 * `SnackbarHost` and light system `Toast` capsules.
 */
@Composable
fun RavenSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    bottomClearance: Dp = 0.dp,
    applySafeDrawingInsets: Boolean = true,
    toneResolver: (SnackbarData) -> RavenSnackbarTone = { RavenSnackbarTone.NEUTRAL },
) {
    val insetsModifier = if (applySafeDrawingInsets) {
        Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
        )
    } else {
        Modifier
    }
    val extraBottom = maxOf(bottomClearance, LocalRavenSnackbarBottomClearance.current).coerceAtLeast(0.dp)
    SnackbarHost(
        hostState = hostState,
        modifier = modifier
            .then(insetsModifier)
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp + extraBottom),
    ) { data ->
        RavenSnackbar(
            snackbarData = data,
            tone = toneResolver(data),
        )
    }
}

/**
 * Single HarmonyOS Dark snackbar surface (`surface2` fill, `0.5dp` hairline/outline rim, `12dp`
 * [RavenShapes.ControlShape], `3dp` left semantic color bar, `18dp` semantic icon, and AA copy).
 */
@Composable
fun RavenSnackbar(
    snackbarData: SnackbarData,
    modifier: Modifier = Modifier,
    tone: RavenSnackbarTone = RavenSnackbarTone.NEUTRAL,
) {
    val reduceTransparency = LocalReduceTransparency.current
    val palette = resolveRavenSnackbarColors(
        colors = LocalRavenColors.current,
        reduceTransparency = reduceTransparency,
        tone = tone,
    )
    val liveMode = if (tone == RavenSnackbarTone.ERROR || tone == RavenSnackbarTone.WARNING) {
        LiveRegionMode.Assertive
    } else {
        LiveRegionMode.Polite
    }
    val actionLabel = snackbarData.visuals.actionLabel
    val fontScale = LocalDensity.current.fontScale
    val rimBrush = if (reduceTransparency) {
        SolidColor(palette.border)
    } else {
        Brush.linearGradient(
            0f to Color.White.copy(alpha = 0.22f),
            0.42f to palette.border,
            1f to Color.White.copy(alpha = 0.10f),
        )
    }
    BoxWithConstraints(
        modifier = modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .ravenElevation(RavenElevationLevel.Overlay, cornerRadius = 16.dp)
            .clip(SnackbarShape)
            .background(palette.container)
            .then(
                if (reduceTransparency) Modifier
                else Modifier.background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.055f), Color.Transparent))),
            )
            .drawBehind {
                val barW = 3.dp.toPx()
                val insetY = 9.dp.toPx()
                val barH = (size.height - insetY * 2f).coerceAtLeast(barW)
                drawRoundRect(
                    color = palette.accent,
                    topLeft = Offset(5.dp.toPx(), (size.height - barH) * 0.5f),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f),
                )
            }
            .border(if (reduceTransparency) 1.dp else 0.6.dp, rimBrush, SnackbarShape)
            .semantics { liveRegion = liveMode }
            .padding(start = 17.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
    ) {
        val stackAction = !actionLabel.isNullOrBlank() && (fontScale >= 1.5f || maxWidth < 360.dp)
        if (stackAction) {
            SnackbarStackedContent(snackbarData, tone, palette, actionLabel.orEmpty())
        } else {
            SnackbarInlineContent(snackbarData, tone, palette, actionLabel)
        }
    }
}

@Composable
private fun SnackbarInlineContent(
    snackbarData: SnackbarData,
    tone: RavenSnackbarTone,
    palette: RavenSnackbarColors,
    actionLabel: String?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(resolveSnackbarToneIcon(tone), contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
        Text(
            text = snackbarData.visuals.message,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.messageInk,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!actionLabel.isNullOrBlank()) {
            RavenTextButton(text = actionLabel, onClick = { snackbarData.performAction() }, tone = RavenTextButtonTone.Accent)
        }
        if (snackbarData.visuals.withDismissAction) {
            RavenIconButton(
                icon = RavenIcons.Outlined.Close,
                contentDescription = "关闭提示",
                onClick = { snackbarData.dismiss() },
                tint = palette.dismissIconTint,
                iconSize = 18.dp,
            )
        }
    }
}

@Composable
private fun SnackbarStackedContent(
    snackbarData: SnackbarData,
    tone: RavenSnackbarTone,
    palette: RavenSnackbarColors,
    actionLabel: String,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(resolveSnackbarToneIcon(tone), contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
            Text(
                text = snackbarData.visuals.message,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.messageInk,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (snackbarData.visuals.withDismissAction) {
                RavenIconButton(
                    icon = RavenIcons.Outlined.Close,
                    contentDescription = "关闭提示",
                    onClick = { snackbarData.dismiss() },
                    tint = palette.dismissIconTint,
                    iconSize = 18.dp,
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RavenTextButton(text = actionLabel, onClick = { snackbarData.performAction() }, tone = RavenTextButtonTone.Accent)
        }
    }
}
