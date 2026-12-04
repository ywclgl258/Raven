package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun RavenIncognitoStrip(
    visible: Boolean,
    motionReduced: Boolean,
    onExitIncognito: (() -> Unit)?,
) {
    val colors = LocalRavenColors.current
    val easing = RavenMotion.HarmonyDecelerationEasing
    AnimatedVisibility(
        visible = visible,
        enter = if (motionReduced) fadeIn(snap()) else {
            expandVertically(animationSpec = tween(durationMillis = 200, easing = easing)) +
                fadeIn(animationSpec = tween(durationMillis = 180, easing = easing))
        },
        exit = if (motionReduced) fadeOut(snap()) else {
            shrinkVertically(animationSpec = tween(durationMillis = 180, easing = easing)) +
                fadeOut(animationSpec = tween(durationMillis = 140, easing = easing))
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface2)
                    .statusBarsPadding()
                    .padding(
                        start = 14.dp,
                        end = if (onExitIncognito != null) 4.dp else 14.dp,
                        top = if (onExitIncognito != null) 0.dp else 6.dp,
                        bottom = if (onExitIncognito != null) 0.dp else 6.dp,
                    )
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("raven_incognito_strip"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(colors.crimson))
                Text(
                    text = "无痕模式已开启 · 暂停保存历史、搜索与浏览进度",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onExitIncognito != null) RavenExitIncognitoButton(onExitIncognito)
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        }
    }
}

@Composable
private fun RavenExitIncognitoButton(onExitIncognito: () -> Unit) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val borderColor = if (LocalReduceTransparency.current) colors.outlineSubtle else colors.hairline
    val exitInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .sizeIn(minWidth = RavenMinTouchTargetSize, minHeight = RavenMinTouchTargetSize)
            .ravenSpringPress(interactionSource = exitInteraction)
            .clickable(
                interactionSource = exitInteraction,
                indication = null,
                role = Role.Button,
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onExitIncognito()
                },
            )
            .semantics { contentDescription = "退出无痕模式" }
            .testTag("raven_incognito_exit"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(RavenShapes.PillShape)
                .background(colors.surface3)
                .border(0.5.dp, borderColor, RavenShapes.PillShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "退出",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.inkPrimary,
                maxLines = 1,
            )
        }
    }
}
