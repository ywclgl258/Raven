package com.raven.app.core.designsystem.component

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun TutorialHeaderRow(
    featureTitle: String,
    onClose: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.crimson.copy(alpha = 0.16f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "功能导览",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.crimson,
                    maxLines = 1,
                )
            }
            Text(
                text = featureTitle,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .semantics { heading() },
            )
        }
        RavenIconButton(
            icon = RavenIcons.Outlined.Close,
            contentDescription = "关闭引导",
            onClick = onClose,
            tint = colors.inkSecondary,
            iconSize = 18.dp,
        )
    }
}

@Composable
internal fun TutorialFooterActions(
    canGoBack: Boolean,
    isLastStep: Boolean,
    onPrevious: () -> Unit,
    onNextOrComplete: () -> Unit,
    onSkipAll: (() -> Unit)?,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RavenButtonRow(
            secondary = if (canGoBack) {
                { buttonModifier ->
                    RavenSecondaryButton(
                        text = "上一步",
                        onClick = onPrevious,
                        modifier = buttonModifier,
                    )
                }
            } else {
                null
            },
            primary = { buttonModifier ->
                RavenPrimaryButton(
                    text = if (isLastStep) "知道了" else "下一步",
                    onClick = onNextOrComplete,
                    modifier = buttonModifier,
                )
            },
        )
        if (onSkipAll != null) {
            RavenTextButton(
                text = "跳过全部引导",
                onClick = onSkipAll,
                tone = RavenTextButtonTone.Neutral,
                size = RavenButtonSize.Small,
            )
        }
    }
}

@Composable
internal fun TutorialStepCard(step: RavenTutorialStep) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.75.dp, colors.outlineSubtle, RavenShapes.CardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.crimson.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = step.icon,
                    contentDescription = null,
                    tint = colors.crimson,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                if (!step.badge.isNullOrBlank()) {
                    Text(
                        text = step.badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.crimson,
                    )
                }
                Text(
                    text = step.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.inkPrimary,
                )
            }
        }
        Text(
            text = step.description,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
}

@Composable
internal fun TutorialStepDots(
    count: Int,
    activeIndex: Int,
    motionReduced: Boolean,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (idx in 0 until count) {
            val active = idx == activeIndex
            val dotWidth by animateDpAsState(
                targetValue = if (active) 18.dp else 6.dp,
                animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
                label = "ravenTutorialDotWidth",
            )
            Box(
                modifier = Modifier
                    .padding(horizontal = 3.dp)
                    .size(width = dotWidth, height = 6.dp)
                    .clip(CircleShape)
                    .background(
                        if (active) colors.crimson else colors.outlineSubtle,
                    ),
            )
        }
    }
}

internal fun tutorialStepContentTransform(
    forward: Boolean,
    motionReduced: Boolean,
): ContentTransform {
    if (motionReduced) {
        return fadeIn(snap()) togetherWith fadeOut(snap())
    }
    val direction = if (forward) 1 else -1
    val slideSpring = spring(
        dampingRatio = 0.86f,
        stiffness = 440f,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    )
    return (
        slideInHorizontally(slideSpring) { width -> (width * 0.12f * direction).toInt() } +
            fadeIn(tween(160))
        ) togetherWith (
        slideOutHorizontally(slideSpring) { width -> -(width * 0.12f * direction).toInt() } +
            fadeOut(tween(110))
        )
}
