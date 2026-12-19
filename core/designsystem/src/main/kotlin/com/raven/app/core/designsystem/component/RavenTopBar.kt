package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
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

/** Shared default empty trailing-actions sentinel avoiding unused glass-capsule allocation. */
internal val EmptyRavenTopBarActions: @Composable RowScope.() -> Unit = {}

/** App bar with a scroll-linked backdrop, interpolated title and optional slots. */
@Composable
fun RavenTopBar(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    titleContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = EmptyRavenTopBarActions,
    style: RavenTopBarStyle = RavenTopBarStyle(),
) {
    val clampedCollapse = if (style.collapseFraction.isFinite()) style.collapseFraction.coerceIn(0f, 1f) else 0f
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
        frosted = style.frosted,
        frostedFraction = style.frostedFraction,
        frostedFractionProvider = style.frostedFractionProvider,
        showBottomHairline = style.showBottomHairline,
        applyStatusBarsPadding = style.applyStatusBarsPadding,
        ambientTint = style.ambientTint,
        ambientGlowAlpha = style.ambientGlowAlpha,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (style.applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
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
                        title, subtitle, resolvedTitleStyle,
                        style.titleAlpha, style.titleAlphaProvider, style.exposeTitleSemantics,
                    )
                }
            }
            RavenTopBarActionsCapsule(actions = actions)
        }
    }
}

/**
 * iOS 26 unified Liquid Glass trailing-action capsule: wraps non-empty top-bar actions into one
 * refractive floating glass pill in a single composition pass and collapses cleanly to `0×0`
 * whenever [actions] emits no visible children.
 */
@Composable
private fun RavenTopBarActionsCapsule(actions: @Composable RowScope.() -> Unit) {
    if (actions === EmptyRavenTopBarActions) return
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val collapseWhenEmpty = Modifier.layout { measurable, constraints ->
        val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        if (p.width <= 0 || p.height <= 0) {
            layout(0, 0) {}
        } else {
            val pad = 2.dp.roundToPx()
            layout(p.width + pad * 2, p.height) { p.placeRelative(pad, 0) }
        }
    }
    val innerRow: @Composable () -> Unit = {
        Row(
            modifier = collapseWhenEmpty,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp),
            content = actions,
        )
    }
    if (reduceTransparency) {
        Box(
            modifier = Modifier
                .clip(RavenShapes.CapsuleShape)
                .background(colors.surface2, RavenShapes.CapsuleShape)
                .border(1.dp, colors.outlineSubtle, RavenShapes.CapsuleShape),
            contentAlignment = Alignment.Center,
        ) { innerRow() }
    } else {
        RavenGlassSurface(
            variant = RavenGlassVariant.Regular,
            tier = RavenMaterialTier.REGULAR,
            shape = RavenShapes.CapsuleShape,
            borderColor = colors.lightRimTop,
            borderWidth = 0.55.dp,
            contentAlignment = Alignment.Center,
            refractionCornerRadius = 24.dp,
        ) { innerRow() }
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
            maxLines = if (subtitle.isNullOrBlank()) 2 else 1,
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
