package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes

@Immutable
internal data class RavenSnackbarColors(
    val container: Color,
    val border: Color,
    val messageInk: Color,
    val dismissIconTint: Color,
)

internal fun resolveRavenSnackbarColors(
    colors: RavenExtendedColors,
    reduceTransparency: Boolean,
): RavenSnackbarColors = RavenSnackbarColors(
    container = colors.surface2,
    border = if (reduceTransparency) colors.outlineSubtle else colors.hairline,
    messageInk = colors.inkPrimary,
    dismissIconTint = colors.inkSecondary,
)

/**
 * Unified Dark Obsidian snackbar host for `:app` and `:feature:*` screens, replacing bare Material 3
 * `SnackbarHost` and light system `Toast` capsules.
 */
@Composable
fun RavenSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    bottomClearance: Dp = 0.dp,
    applySafeDrawingInsets: Boolean = true,
) {
    val insetsModifier = if (applySafeDrawingInsets) {
        Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
        )
    } else {
        Modifier
    }
    val extraBottom = bottomClearance.coerceAtLeast(0.dp)
    SnackbarHost(
        hostState = hostState,
        modifier = modifier
            .then(insetsModifier)
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp + extraBottom),
    ) { data ->
        RavenSnackbar(snackbarData = data)
    }
}

/**
 * Single Dark Obsidian snackbar surface (`surface2` fill, `0.5dp` hairline/outline rim, `12dp`
 * [RavenShapes.ControlShape], AA contrast copy & crimson action button).
 */
@Composable
fun RavenSnackbar(
    snackbarData: SnackbarData,
    modifier: Modifier = Modifier,
) {
    val palette = resolveRavenSnackbarColors(
        colors = LocalRavenColors.current,
        reduceTransparency = LocalReduceTransparency.current,
    )
    Row(
        modifier = modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(palette.container)
            .border(0.5.dp, palette.border, RavenShapes.ControlShape)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = snackbarData.visuals.message,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.messageInk,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val actionLabel = snackbarData.visuals.actionLabel
        if (!actionLabel.isNullOrBlank()) {
            RavenTextButton(
                text = actionLabel,
                onClick = { snackbarData.performAction() },
                tone = RavenTextButtonTone.Accent,
            )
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
