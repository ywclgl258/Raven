package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.rememberRavenInterpolatedTextStyle
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.designsystem.theme.resolveRavenHeightClass
import com.raven.app.core.designsystem.theme.tabular

/** Compact / SHORT-height top bar minimum height. */
internal val RAVEN_TOP_BAR_MIN_HEIGHT_SHORT: Dp = 56.dp

/** Expanded top bar minimum height on non-SHORT wide viewports. */
internal val RAVEN_TOP_BAR_MIN_HEIGHT_EXPANDED: Dp = 64.dp

/** Caps expanded top bar minimum height to `56.dp` under [RavenHeightClass.SHORT]. */
internal fun resolveTopBarMinHeight(
    heightClass: RavenHeightClass,
    expanded: Boolean = true,
): Dp = if (expanded && heightClass != RavenHeightClass.SHORT) {
    RAVEN_TOP_BAR_MIN_HEIGHT_EXPANDED
} else {
    RAVEN_TOP_BAR_MIN_HEIGHT_SHORT
}

/** App bar with a scroll-linked backdrop, interpolated title and optional slots. */
@Composable
fun RavenTopBar(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    frosted: Boolean = false,
    showBottomHairline: Boolean = true,
    applyStatusBarsPadding: Boolean = true,
    navigationIcon: (@Composable () -> Unit)? = null,
    titleContent: (@Composable () -> Unit)? = null,
    collapseFraction: Float = 0f,
    frostedFraction: Float? = null,
    ambientTint: Color? = null,
    ambientGlowAlpha: Float = 0.12f,
    titleAlpha: Float = 1f,
    exposeTitleSemantics: Boolean = !titleAlpha.isFinite() || titleAlpha >= 0.5f,
    frostedFractionProvider: (() -> Float)? = null,
    titleAlphaProvider: (() -> Float)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val clampedCollapse = if (collapseFraction.isFinite()) collapseFraction.coerceIn(0f, 1f) else 0f
    val windowSize = rememberRavenWindowSize()
    val barMinHeight = resolveTopBarMinHeight(
        heightClass = resolveRavenHeightClass(windowSize.heightDp),
        expanded = clampedCollapse < 0.5f && windowSize.widthDp >= RavenLayout.BREAKPOINT_LG_DP,
    )
    val resolvedTitleStyle = rememberRavenInterpolatedTextStyle(
        restStyle = MaterialTheme.typography.titleLarge,
        emphasizedStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        fraction = clampedCollapse,
        restWidth = 100f,
        emphasizedWidth = 98f,
    )
    RavenTopBarContainer(
        modifier = modifier,
        frosted = frosted,
        frostedFraction = frostedFraction,
        frostedFractionProvider = frostedFractionProvider,
        showBottomHairline = showBottomHairline,
        applyStatusBarsPadding = applyStatusBarsPadding,
        ambientTint = ambientTint,
        ambientGlowAlpha = ambientGlowAlpha,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
                .heightIn(min = barMinHeight)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (navigationIcon != null) {
                navigationIcon()
                Spacer(modifier = Modifier.width(4.dp))
            }
            Box(Modifier.weight(1f).padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
                when {
                    titleContent != null -> titleContent()
                    !title.isNullOrBlank() -> RavenTopBarTitle(
                        title, subtitle, resolvedTitleStyle, titleAlpha, titleAlphaProvider, exposeTitleSemantics,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                content = actions,
            )
        }
    }
}

@Composable
private fun RavenTopBarTitle(
    title: String,
    subtitle: String?,
    style: TextStyle,
    titleAlpha: Float,
    titleAlphaProvider: (() -> Float)?,
    exposeTitleSemantics: Boolean,
) {
    val colors = LocalRavenColors.current
    Column(
        verticalArrangement = Arrangement.spacedBy(1.dp),
        modifier = Modifier
            .graphicsLayer {
                val rawAlpha = titleAlphaProvider?.invoke() ?: titleAlpha
                alpha = if (rawAlpha.isFinite()) rawAlpha.coerceIn(0f, 1f) else 1f
            }
            .then(if (!exposeTitleSemantics) Modifier.clearAndSetSemantics {} else Modifier),
    ) {
        Text(
            text = title,
            style = style,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Minimalist Raven wordmark with signature Raven Crimson dot accent.
 */
@Composable
fun RavenBrandWordmark(
    modifier: Modifier = Modifier,
    title: String = "RAVEN",
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.5).sp,
            ),
            color = colors.inkPrimary,
            maxLines = 1,
        )
        Box(
            modifier = Modifier.padding(bottom = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (!reduceTransparency) {
                Box(
                    modifier = Modifier
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(colors.accentGlow.copy(alpha = 0.28f)),
                )
            }
            RavenLivingBrandDot(size = 5.dp, color = colors.crimson)
        }
    }
}
