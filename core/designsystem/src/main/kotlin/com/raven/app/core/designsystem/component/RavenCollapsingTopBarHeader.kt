package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.rememberRavenVariableFontFamily
import com.raven.app.core.designsystem.theme.tabular

/**
 * Apple HIG large-title landmark placed as the first item of a `LazyColumn` beneath a floating
 * [RavenTopBar] / [RavenCollapsingLargeTitleTopBar].
 *
 * Smoothly fades out and applies subtle start-anchored scale/lift inside `graphicsLayer` (zero
 * recomposition during scroll; spatial motion disabled when [LocalMotionReduced] is true). Clears
 * semantics once `collapseFraction >= 0.5f` so the collapsed top-bar heading is never duplicated.
 */
@Composable
fun RavenLargeTitleHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    collapseFraction: Float = 0f,
    topSpacerHeight: Dp = 56.dp,
    applyStatusBarsPadding: Boolean = true,
    collapseFractionProvider: (() -> Float)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val motionReduced = LocalMotionReduced.current
    val layoutDirection = LocalLayoutDirection.current
    val readCollapse: () -> Float = {
        val raw = collapseFractionProvider?.invoke() ?: collapseFraction
        if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f
    }
    val collapsedOwnsSemantics by remember(collapseFractionProvider, collapseFraction) {
        derivedStateOf { shouldCollapsedTopBarOwnTitleSemantics(readCollapse()) }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = topSpacerHeight + 4.dp,
                bottom = 8.dp,
            )
            .graphicsLayer {
                val clampedCollapse = readCollapse()
                alpha = computeLargeTitleHeaderAlpha(clampedCollapse)
                if (!motionReduced) {
                    val pivotX = if (layoutDirection == LayoutDirection.Rtl) 1f else 0f
                    transformOrigin = TransformOrigin(pivotX, 0.5f)
                    val scale = 1f - 0.06f * clampedCollapse
                    scaleX = scale
                    scaleY = scale
                    translationY = -clampedCollapse * 10.dp.toPx()
                }
            }
            .then(
                if (collapsedOwnsSemantics) {
                    Modifier.clearAndSetSemantics {}
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LargeTitleTextColumn(title = title, subtitle = subtitle)
        if (trailingContent != null) {
            trailingContent()
        }
    }
}

@Composable
private fun RowScope.LargeTitleTextColumn(
    title: String,
    subtitle: String?,
) {
    val colors = LocalRavenColors.current
    val baseHeadline = MaterialTheme.typography.headlineLarge
    val displayFamily = rememberRavenVariableFontFamily(
        weight = (baseHeadline.fontWeight?.weight ?: 700),
        opticalSizeSp = if (baseHeadline.fontSize.isSp) baseHeadline.fontSize.value else 26f,
    )
    val headlineStyle = remember(baseHeadline, displayFamily) { baseHeadline.copy(fontFamily = displayFamily) }
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title,
            style = headlineStyle,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Convenience floating top bar pre-wired for [RavenLargeTitleHeader] pairing:
 * fades its frosted backdrop, `0.5dp` hairline, optical variable-font title morph, and title
 * opacity in tandem with [collapseFraction] (`0f..1f`).
 */
@Composable
fun RavenCollapsingLargeTitleTopBar(
    title: String,
    modifier: Modifier = Modifier,
    collapseFraction: Float = 0f,
    subtitle: String? = null,
    applyStatusBarsPadding: Boolean = true,
    ambientTint: Color? = null,
    ambientGlowAlpha: Float = 0.12f,
    collapseFractionProvider: (() -> Float)? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = EmptyRavenTopBarActions,
) {
    val readCollapse: () -> Float = {
        val raw = collapseFractionProvider?.invoke() ?: collapseFraction
        if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f
    }
    val showHairline by remember(collapseFractionProvider, collapseFraction) {
        derivedStateOf { readCollapse() > 0.05f }
    }
    val exposeTitleSemantics by remember(collapseFractionProvider, collapseFraction) {
        derivedStateOf { shouldCollapsedTopBarOwnTitleSemantics(readCollapse()) }
    }
    RavenTopBar(
        modifier = modifier,
        title = title,
        subtitle = subtitle,
        navigationIcon = navigationIcon,
        actions = actions,
        style = RavenTopBarStyle(
            collapseFraction = if (collapseFractionProvider != null) 1f else readCollapse(),
            frostedFraction = if (collapseFractionProvider != null) null else readCollapse(),
            frostedFractionProvider = if (collapseFractionProvider != null) readCollapse else null,
            showBottomHairline = showHairline,
            applyStatusBarsPadding = applyStatusBarsPadding,
            ambientTint = ambientTint,
            ambientGlowAlpha = ambientGlowAlpha,
            titleAlpha = if (collapseFractionProvider != null) 1f else computeCollapsedTopBarTitleAlpha(readCollapse()),
            titleAlphaProvider = if (collapseFractionProvider != null) {
                { computeCollapsedTopBarTitleAlpha(readCollapse()) }
            } else {
                null
            },
            exposeTitleSemantics = exposeTitleSemantics,
        ),
    )
}
