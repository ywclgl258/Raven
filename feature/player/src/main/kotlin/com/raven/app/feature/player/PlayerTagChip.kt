package com.raven.app.feature.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun PlayerTagStatusIcon(tagDisplay: PlayerTagDisplay, colors: RavenExtendedColors) {
    if (tagDisplay.isBlocked) {
        Icon(
            imageVector = RavenIcons.Outlined.Block,
            contentDescription = null,
            tint = colors.error,
            modifier = Modifier.size(13.dp),
        )
    } else if (tagDisplay.isSubscribed) {
        Icon(
            imageVector = RavenIcons.Filled.NotificationsActive,
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(13.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayerTagChip(
    tagDisplay: PlayerTagDisplay,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val colorSpec = if (motionReduced) {
        snap<androidx.compose.ui.graphics.Color>()
    } else {
        tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
    }
    val container by animateColorAsState(
        targetValue = when {
            tagDisplay.isBlocked -> colors.error.copy(alpha = 0.14f)
            tagDisplay.isSubscribed -> colors.crimson.copy(alpha = 0.15f)
            else -> colors.surface1
        },
        animationSpec = colorSpec,
        label = "playerTagContainer",
    )
    val border by animateColorAsState(
        targetValue = when {
            tagDisplay.isBlocked -> colors.error.copy(alpha = 0.40f)
            tagDisplay.isSubscribed -> colors.crimson.copy(alpha = 0.40f)
            else -> colors.hairline
        },
        animationSpec = colorSpec,
        label = "playerTagBorder",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            tagDisplay.isBlocked -> colors.error
            tagDisplay.isSubscribed -> colors.crimson
            else -> colors.inkPrimary
        },
        animationSpec = colorSpec,
        label = "playerTagText",
    )

    Row(
        modifier = Modifier
            .clip(RavenShapes.PillShape)
            .background(container)
            .border(0.5.dp, border, RavenShapes.PillShape)
            .ravenSpringPress()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        PlayerTagStatusIcon(tagDisplay, colors)
        Text(
            text = tagDisplay.displayLabel,
            style = MaterialTheme.typography.labelMedium.copy(
                textDecoration = if (tagDisplay.isBlocked) TextDecoration.LineThrough else TextDecoration.None,
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
