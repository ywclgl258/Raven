package com.raven.app.core.designsystem.component

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode

/** Shared Boss Key privacy blur radius aligned with [RavenImage] on Android 12+ (API 31+). */
val RavenSafeCoverBlurRadius: Dp = 18.dp

/**
 * Visual strategy applied by [RavenImage], [RavenSafeCoverBox], and [Modifier.ravenSafeCoverOverlay]
 * when [LocalSafeCoverMode] is active.
 */
enum class RavenSafeCoverVisualMode {
    NONE,
    NATIVE_BLUR,
    OBSIDIAN_MASK,
}

/**
 * Resolves the safe-cover visual mode across Android API levels:
 * - Disabled or `allowPrivacyBlur == false` -> [RavenSafeCoverVisualMode.NONE]
 * - API 31+ -> [RavenSafeCoverVisualMode.NATIVE_BLUR]
 * - API 24–30 -> [RavenSafeCoverVisualMode.OBSIDIAN_MASK]
 */
fun resolveSafeCoverVisualMode(
    safeCoverMode: Boolean,
    allowPrivacyBlur: Boolean,
    sdkInt: Int = Build.VERSION.SDK_INT,
): RavenSafeCoverVisualMode = when {
    !safeCoverMode || !allowPrivacyBlur -> RavenSafeCoverVisualMode.NONE
    sdkInt >= Build.VERSION_CODES.S -> RavenSafeCoverVisualMode.NATIVE_BLUR
    else -> RavenSafeCoverVisualMode.OBSIDIAN_MASK
}

/**
 * Lightweight Boss Key modifier for local [android.graphics.Bitmap] thumbnails, reader previews, and
 * custom image surfaces that cannot use [RavenImage]. Matches [RavenImage]'s API 31+ blur + scrim
 * and API 24–30 HarmonyOS Dark mask policy.
 */
@Composable
fun Modifier.ravenSafeCoverOverlay(
    allowPrivacyBlur: Boolean = true,
): Modifier {
    val mode = resolveSafeCoverVisualMode(
        safeCoverMode = LocalSafeCoverMode.current,
        allowPrivacyBlur = allowPrivacyBlur,
    )
    if (mode == RavenSafeCoverVisualMode.NONE) return this

    val colors = LocalRavenColors.current
    return when (mode) {
        RavenSafeCoverVisualMode.NONE -> this
        RavenSafeCoverVisualMode.NATIVE_BLUR -> this
            .clipToBounds()
            .testTag("raven_image_safe_cover")
            .drawWithContent {
                drawContent()
                drawRect(colors.canvas.copy(alpha = 0.24f))
            }
            .blur(RavenSafeCoverBlurRadius)
        RavenSafeCoverVisualMode.OBSIDIAN_MASK -> {
            val maskBrush = Brush.verticalGradient(
                colors = listOf(
                    colors.surface2.copy(alpha = 0.96f),
                    colors.surface1.copy(alpha = 0.98f),
                ),
            )
            this
                .clipToBounds()
                .testTag("raven_image_safe_cover")
                .drawWithContent {
                    drawContent()
                    drawRect(maskBrush)
                }
        }
    }
}

/**
 * Drop-in Boss Key wrapper for local [android.graphics.Bitmap] thumbnails and scrubber previews.
 * Visual behavior is 100% aligned with [RavenImage] (API 31+ `18dp` blur + subtle canvas scrim +
 * `VisibilityOff` icon; API 24–30 opaque HarmonyOS Dark gradient veil + `VisibilityOff` icon).
 */
@Composable
fun RavenSafeCoverBox(
    modifier: Modifier = Modifier,
    allowPrivacyBlur: Boolean = true,
    showHiddenIcon: Boolean = true,
    iconSize: Dp = 20.dp,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val mode = resolveSafeCoverVisualMode(
        safeCoverMode = LocalSafeCoverMode.current,
        allowPrivacyBlur = allowPrivacyBlur,
    )
    Box(
        modifier = modifier.clipToBounds(),
        contentAlignment = contentAlignment,
    ) {
        val blurModifier = if (mode == RavenSafeCoverVisualMode.NATIVE_BLUR) {
            Modifier.blur(RavenSafeCoverBlurRadius)
        } else {
            Modifier
        }
        Box(
            modifier = blurModifier,
            contentAlignment = contentAlignment,
            content = content,
        )
        RavenSafeCoverVeil(
            mode = mode,
            showHiddenIcon = showHiddenIcon,
            iconSize = iconSize,
            modifier = Modifier.matchParentSize(),
        )
    }
}

@Composable
internal fun RavenSafeCoverVeil(
    mode: RavenSafeCoverVisualMode,
    modifier: Modifier = Modifier,
    showHiddenIcon: Boolean = true,
    iconSize: Dp = 20.dp,
) {
    if (mode == RavenSafeCoverVisualMode.NONE) return
    val colors = LocalRavenColors.current
    val backgroundModifier = when (mode) {
        RavenSafeCoverVisualMode.NONE -> return
        RavenSafeCoverVisualMode.NATIVE_BLUR -> Modifier.background(colors.canvas.copy(alpha = 0.24f))
        RavenSafeCoverVisualMode.OBSIDIAN_MASK -> Modifier.background(
            Brush.verticalGradient(
                colors = listOf(
                    colors.surface2.copy(alpha = 0.96f),
                    colors.surface1.copy(alpha = 0.98f),
                ),
            ),
        )
    }
    val iconTint = if (mode == RavenSafeCoverVisualMode.NATIVE_BLUR) {
        colors.inkPrimary.copy(alpha = 0.56f)
    } else {
        colors.inkTertiary.copy(alpha = 0.72f)
    }
    Box(
        modifier = modifier
            .then(backgroundModifier)
            .testTag("raven_image_safe_cover"),
        contentAlignment = Alignment.Center,
    ) {
        if (showHiddenIcon) {
            Icon(
                imageVector = RavenIcons.Outlined.VisibilityOff,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}
