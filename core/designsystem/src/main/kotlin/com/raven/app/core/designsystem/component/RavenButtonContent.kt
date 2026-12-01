package com.raven.app.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion

private enum class ButtonIconState { Idle, Loading, Success, Failure, Hidden }

@Composable
internal fun RavenButtonContent(
    text: String,
    loading: Boolean,
    success: Boolean,
    leadingIcon: ImageVector?,
    trailingIcon: ImageVector?,
    iconSize: Dp,
    indicatorColor: Color,
    fontWeight: FontWeight,
    failure: Boolean = false,
    maxLines: Int = 1,
) {
    val state = when {
        loading -> ButtonIconState.Loading
        failure -> ButtonIconState.Failure
        success -> ButtonIconState.Success
        else -> ButtonIconState.Idle
    }
    val leadingSlot = Modifier.padding(end = 6.dp)
    when {
        leadingIcon != null -> RavenButtonIconSlot(state, leadingIcon, iconSize, indicatorColor, leadingSlot)
        trailingIcon == null -> RavenOptionalButtonIndicator(state, iconSize, indicatorColor, leadingSlot)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = fontWeight),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
    if (trailingIcon != null) {
        val trailingState = when {
            leadingIcon == null -> state
            state == ButtonIconState.Idle -> ButtonIconState.Idle
            else -> ButtonIconState.Hidden
        }
        RavenButtonIconSlot(trailingState, trailingIcon, iconSize, indicatorColor, Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun RavenOptionalButtonIndicator(
    state: ButtonIconState,
    iconSize: Dp,
    indicatorColor: Color,
    modifier: Modifier,
) {
    val visible = state != ButtonIconState.Idle
    if (LocalMotionReduced.current) {
        if (visible) RavenButtonIconSlot(state, null, iconSize, indicatorColor, modifier)
        return
    }
    AnimatedVisibility(
        visible = visible,
        enter = expandHorizontally(tween(RavenMotion.LABEL_SWAP_MS, easing = RavenMotion.HarmonyDecelerationEasing)),
        exit = shrinkHorizontally(tween(RavenMotion.LABEL_EXIT_MS, easing = RavenMotion.HarmonyStandardEasing)),
    ) {
        RavenButtonIconSlot(state, null, iconSize, indicatorColor, modifier)
    }
}

@Composable
private fun RavenButtonIconSlot(
    state: ButtonIconState,
    idleIcon: ImageVector?,
    iconSize: Dp,
    indicatorColor: Color,
    modifier: Modifier,
) {
    val motionReduced = LocalMotionReduced.current
    Box(modifier = modifier.size(iconSize), contentAlignment = Alignment.Center) {
        if (motionReduced) {
            RavenButtonIcon(state, idleIcon, iconSize, indicatorColor, motionReduced = true)
        } else {
            AnimatedContent(
                targetState = state,
                contentAlignment = Alignment.Center,
                transitionSpec = {
                    val enter = fadeIn(tween(RavenMotion.LABEL_SWAP_MS, easing = RavenMotion.HarmonyDecelerationEasing))
                    val exit = fadeOut(tween(RavenMotion.LABEL_EXIT_MS, easing = RavenMotion.HarmonyStandardEasing))
                    (enter togetherWith exit).using(null)
                },
                label = "ravenButtonIconSlot",
            ) { target ->
                RavenButtonIcon(target, idleIcon, iconSize, indicatorColor, motionReduced = false)
            }
        }
    }
}

@Composable
private fun RavenButtonIcon(
    state: ButtonIconState,
    idleIcon: ImageVector?,
    iconSize: Dp,
    indicatorColor: Color,
    motionReduced: Boolean,
) {
    val spinnerTint = LocalContentColor.current
    when (state) {
        ButtonIconState.Loading -> if (motionReduced) {
            RavenMorphIcon(RavenMorphIcons.Refresh, tint = spinnerTint, size = iconSize)
        } else {
            RavenCircularProgress(
                color = spinnerTint,
                trackColor = spinnerTint.copy(alpha = 0.22f),
                strokeWidth = 2.dp,
                modifier = Modifier.size(iconSize - 2.dp),
            )
        }
        ButtonIconState.Success -> RavenMorphIcon(RavenMorphIcons.Check, tint = indicatorColor, size = iconSize)
        ButtonIconState.Failure -> RavenMorphIcon(RavenMorphIcons.Close, tint = indicatorColor, size = iconSize)
        ButtonIconState.Idle -> idleIcon?.let {
            Icon(it, contentDescription = null, modifier = Modifier.size(iconSize))
        }
        ButtonIconState.Hidden -> Unit
    }
}
