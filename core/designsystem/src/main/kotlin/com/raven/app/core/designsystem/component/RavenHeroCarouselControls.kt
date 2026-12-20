package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import kotlinx.coroutines.launch
import kotlin.math.abs

internal fun formatHeroPageCounter(currentPage: Int, itemCount: Int): String {
    val safeTotal = itemCount.coerceAtLeast(1)
    val safePage = currentPage.coerceIn(0, safeTotal - 1) + 1
    return "第 $safePage 页，共 $safeTotal 页"
}

@Composable
internal fun HeroCarouselControls(
    pagerState: PagerState,
    itemCount: Int,
    paused: Boolean,
    onTogglePause: (() -> Unit)?,
    motionReduced: Boolean,
    autoAdvanceProgress: FloatState?,
    modifier: Modifier = Modifier,
) {
    val feedback = LocalRavenFeedback.current
    val scope = rememberCoroutineScope()
    val currentPage = pagerState.currentPage.coerceIn(0, itemCount - 1)
    val scroll = rememberScrollState()
    val step = with(LocalDensity.current) { RavenMinTouchTargetSize.roundToPx() }
    LaunchedEffect(currentPage, scroll.viewportSize, step, motionReduced, itemCount) {
        if (scroll.viewportSize == 0) return@LaunchedEffect
        val target = (currentPage * step - (scroll.viewportSize - step) / 2).coerceIn(0, scroll.maxValue)
        if (target == scroll.value) return@LaunchedEffect
        if (motionReduced) scroll.scrollTo(target) else scroll.animateScrollTo(target, RavenMotion.navTransitionSpec())
    }
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
                .horizontalScroll(scroll)
                .semantics {
                    contentDescription = formatHeroPageCounter(currentPage, itemCount)
                }
                .testTag("hero_page_indicators"),
        ) {
            repeat(itemCount) { index ->
                val active = currentPage == index
                HeroPageIndicator(
                    pagerState = pagerState,
                    index = index,
                    active = active,
                    motionReduced = motionReduced,
                    autoAdvanceProgress = autoAdvanceProgress,
                    onClick = {
                        if (!active) {
                            feedback.perform(RavenFeedbackEffect.TAB_SWITCH)
                            scope.launch {
                                if (motionReduced) pagerState.scrollToPage(index)
                                else pagerState.animateScrollToPage(
                                    index, animationSpec = RavenMotion.navTransitionSpec(RavenMotion.PUSH_TRANSITION_DURATION_MS),
                                )
                            }
                        }
                    },
                )
            }
        }
        if (onTogglePause != null) HeroPauseToggle(paused, onTogglePause)
    }
}

@Composable
private fun HeroPageIndicator(
    pagerState: PagerState,
    index: Int,
    active: Boolean,
    motionReduced: Boolean,
    autoAdvanceProgress: FloatState?,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val trackColor = colors.inkPrimary.copy(alpha = 0.28f)
    val activeColor = colors.crimson
    Box(
        modifier = Modifier
            .size(RavenMinTouchTargetSize)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = "第 ${index + 1} 张推荐"
                selected = active
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 26.dp, height = 6.dp)
                .drawBehind {
                    val indicatorFraction = if (motionReduced) {
                        if (active) 1f else 0f
                    } else if (index < pagerState.pageCount) {
                        1f - abs(pagerState.getOffsetDistanceInPages(index)).coerceIn(0f, 1f)
                    } else 0f
                    val trackWidth = size.height + (size.width - size.height) * indicatorFraction
                    val origin = Offset((size.width - trackWidth) / 2f, 0f)
                    val radius = CornerRadius(size.height / 2f)
                    drawRoundRect(
                        color = trackColor,
                        topLeft = origin,
                        size = Size(trackWidth, size.height),
                        cornerRadius = radius,
                    )
                    if (indicatorFraction > 0.02f) {
                        val fillFraction = if (autoAdvanceProgress != null && active && !pagerState.isScrollInProgress) {
                            autoAdvanceProgress.floatValue.coerceIn(0.08f, 1f)
                        } else {
                            indicatorFraction
                        }
                        val fillWidth = trackWidth * fillFraction
                        val start = if (layoutDirection == LayoutDirection.Rtl) trackWidth - fillWidth else 0f
                        drawRoundRect(
                            color = activeColor.copy(alpha = (0.35f + 0.65f * indicatorFraction).coerceIn(0f, 1f)),
                            topLeft = origin.copy(x = origin.x + start),
                            size = Size(fillWidth, size.height),
                            cornerRadius = radius,
                        )
                    }
                },
        )
    }
}

@Composable
private fun HeroPauseToggle(paused: Boolean, onTogglePause: () -> Unit) {
    val colors = LocalRavenColors.current
    RavenIconButton(
        onClick = onTogglePause,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { stateDescription = if (paused) "已暂停" else "自动轮播中" }
            .testTag("hero_pause_toggle"),
        contentDescription = if (paused) "恢复轮播" else "暂停轮播",
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(colors.badgeBackdrop)
                .border(0.5.dp, colors.rimHighlight, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            RavenMorphIcon(
                glyph = if (paused) RavenMorphIcons.Play else RavenMorphIcons.Pause,
                tint = colors.inkPrimary,
                size = 16.dp,
                strokeWidth = 1.8.dp,
                springPreset = MorphSpringPreset.SNAPPY,
            )
        }
    }
}
