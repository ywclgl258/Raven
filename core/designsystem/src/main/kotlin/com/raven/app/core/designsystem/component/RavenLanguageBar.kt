package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.ComicLanguage

/** Downward scroll threshold (`dp`) required to auto-collapse the language bar. */
const val RAVEN_LANGUAGE_BAR_COLLAPSE_THRESHOLD_DP: Float = 34f
/** Upward scroll threshold (`dp`) required to re-expand a collapsed language bar. */
const val RAVEN_LANGUAGE_BAR_EXPAND_THRESHOLD_DP: Float = 12f
/** Post-selection downward threshold multiplier (`2 * 34dp = 68dp`) protecting manual filter picks. */
const val RAVEN_LANGUAGE_BAR_MANUAL_PROTECT_MULTIPLIER: Float = 2f
/** Font scale at or above which the language bar stays pinned expanded for readability. */
const val RAVEN_LANGUAGE_BAR_LARGE_FONT_SCALE: Float = 1.5f

/** Localized display label for [ComicLanguage] shared across language bar, explore, and settings. */
fun ComicLanguage.displayLabel(): String = when (this) {
    ComicLanguage.ALL -> "全部"
    ComicLanguage.CHINESE -> "中文"
    ComicLanguage.JAPANESE -> "日文"
    ComicLanguage.CHINESE_AND_JAPANESE -> "中＋日"
}

/**
 * Pure 10-rule visibility resolver for [RavenLanguageBar] auto-collapse.
 *
 * Positive [scrollDeltaDp] represents downward feed scrolling; negative represents upward scrolling.
 */
fun resolveLanguageBarVisibility(
    currentlyVisible: Boolean,
    scrollPosition: Int,
    scrollDeltaDp: Float,
    recentlyManuallySelected: Boolean = false,
    hasKeyboardFocus: Boolean = false,
    isInteracting: Boolean = false,
    contentTooShort: Boolean = false,
    fontScale: Float = 1f,
    heightClass: RavenHeightClass = RavenHeightClass.TALL,
): Boolean {
    if (scrollPosition <= 0 || hasKeyboardFocus || isInteracting || contentTooShort ||
        fontScale >= RAVEN_LANGUAGE_BAR_LARGE_FONT_SCALE || heightClass == RavenHeightClass.SHORT
    ) return true
    val collapseThreshold = if (recentlyManuallySelected) {
        RAVEN_LANGUAGE_BAR_COLLAPSE_THRESHOLD_DP * RAVEN_LANGUAGE_BAR_MANUAL_PROTECT_MULTIPLIER
    } else {
        RAVEN_LANGUAGE_BAR_COLLAPSE_THRESHOLD_DP
    }
    return when {
        scrollDeltaDp > collapseThreshold -> false
        scrollDeltaDp < -RAVEN_LANGUAGE_BAR_EXPAND_THRESHOLD_DP -> true
        else -> currentlyVisible
    }
}

/** Returns `true` when the language bar is collapsed while a non-ALL language filter is active. */
fun shouldShowCollapsedLanguageFilterStrip(visible: Boolean, selected: ComicLanguage): Boolean =
    !visible && selected != ComicLanguage.ALL

/** Formats the compact collapsed active-filter pill label (`已筛选：<语言> ×`). */
fun formatCollapsedLanguageFilterLabel(selected: ComicLanguage): String = "已筛选：${selected.displayLabel()} ×"

/**
 * Animated collapsible single-row comic language filter pill strip (`全部 / 中文 / 日文 / 中＋日`)
 * for sites declaring `SiteCapability.LANGUAGE_FILTER`.
 *
 * When collapsed with an active non-ALL language filter, keeps a compact `24dp`
 * `"已筛选：<语言> ×"` indicator strip visible so active filtering is never hidden.
 */
@Composable
fun RavenLanguageBar(
    selected: ComicLanguage,
    onSelected: (ComicLanguage) -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    languages: List<ComicLanguage> = ComicLanguage.entries,
    showBottomHairline: Boolean = true,
) {
    val motionReduced = LocalMotionReduced.current
    val reduceTransparency = LocalReduceTransparency.current
    val enter = languageBarEnter(motionReduced)
    val exit = languageBarExit(motionReduced)

    Column(modifier = modifier.fillMaxWidth()) {
        AnimatedVisibility(visible = visible, enter = enter, exit = exit) {
            ExpandedLanguageBarContent(selected, onSelected, languages, showBottomHairline, reduceTransparency)
        }
        AnimatedVisibility(visible = shouldShowCollapsedLanguageFilterStrip(visible, selected), enter = enter, exit = exit) {
            CollapsedLanguageFilterStrip(selected, { onSelected(ComicLanguage.ALL) }, showBottomHairline, reduceTransparency)
        }
    }
}

private fun languageBarEnter(motionReduced: Boolean): EnterTransition = if (motionReduced) EnterTransition.None else {
    expandVertically(tween(RavenMotion.TAB_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)) +
        fadeIn(tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing))
}

private fun languageBarExit(motionReduced: Boolean): ExitTransition = if (motionReduced) ExitTransition.None else {
    shrinkVertically(tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)) +
        fadeOut(tween(RavenMotion.CHIP_TRANSITION_DURATION_MS - 30, easing = RavenMotion.HarmonyDecelerationEasing))
}

@Composable
private fun ExpandedLanguageBarContent(
    selected: ComicLanguage,
    onSelected: (ComicLanguage) -> Unit,
    languages: List<ComicLanguage>,
    showBottomHairline: Boolean,
    reduceTransparency: Boolean,
) {
    val colors = LocalRavenColors.current
    val stripBrush = remember(colors.canvas, reduceTransparency) {
        if (reduceTransparency) {
            SolidColor(colors.canvas)
        } else {
            Brush.verticalGradient(
                listOf(
                    colors.canvas.copy(alpha = 0.58f),
                    colors.canvas.copy(alpha = 0.32f),
                    Color.Transparent,
                ),
            )
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(stripBrush)
            .testTag("raven_language_bar"),
    ) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(vertical = 2.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(languages, key = { it.name }) { language ->
                RavenFilterChip(
                    label = language.displayLabel(),
                    selected = language == selected,
                    onClick = { onSelected(language) },
                    modifier = Modifier.testTag("lang_pill_${language.name.lowercase()}"),
                )
            }
        }
        if (showBottomHairline && reduceTransparency) LanguageBarBottomHairline(reduceTransparency)
    }
}

@Composable
private fun CollapsedLanguageFilterStrip(
    selected: ComicLanguage,
    onClear: () -> Unit,
    showBottomHairline: Boolean,
    reduceTransparency: Boolean,
) {
    val colors = LocalRavenColors.current
    val stripBrush = remember(colors.canvas, reduceTransparency) {
        if (reduceTransparency) {
            SolidColor(colors.canvas)
        } else {
            Brush.verticalGradient(listOf(colors.canvas.copy(alpha = 0.52f), Color.Transparent))
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(stripBrush)
            .testTag("raven_language_bar_collapsed_pill"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .heightIn(min = 24.dp)
                    .clip(RavenShapes.PillShape)
                    .background(colors.surface2)
                    .border(0.5.dp, colors.controlStroke, RavenShapes.PillShape)
                    .clickable(role = Role.Button, onClickLabel = "清除语言筛选", onClick = onClear)
                    .padding(horizontal = 10.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = formatCollapsedLanguageFilterLabel(selected),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.crimsonText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showBottomHairline && reduceTransparency) LanguageBarBottomHairline(reduceTransparency)
    }
}

@Composable
private fun LanguageBarBottomHairline(reduceTransparency: Boolean) {
    val colors = LocalRavenColors.current
    if (reduceTransparency) {
        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
    } else {
        val specularHairline = remember(colors.hairline, colors.lightRimTop) {
            Brush.horizontalGradient(listOf(colors.hairline, colors.lightRimTop, colors.hairline))
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(specularHairline))
    }
}
