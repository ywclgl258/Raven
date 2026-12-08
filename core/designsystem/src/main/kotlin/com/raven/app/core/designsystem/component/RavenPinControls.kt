package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress

private const val PIN_PAD_PRESSED_SCALE: Float = 0.935f

private val PinDotFillSpring = spring(
    dampingRatio = 0.52f,
    stiffness = 700f,
    visibilityThreshold = 0.002f,
)
private val PinDotClearSpring = spring(
    dampingRatio = 0.78f,
    stiffness = 560f,
    visibilityThreshold = 0.002f,
)
@Composable
internal fun PinIndicatorDot(
    filled: Boolean,
    hasError: Boolean,
    motionReduced: Boolean,
) {
    val colors = LocalRavenColors.current
    val targetScale = resolvePinDotScaleTarget(filled = filled, hasError = hasError)
    val dotScale = remember { Animatable(targetScale) }
    LaunchedEffect(targetScale, filled, motionReduced) {
        if (motionReduced) {
            dotScale.snapTo(targetScale)
        } else {
            dotScale.animateTo(
                targetValue = targetScale,
                animationSpec = if (filled) PinDotFillSpring else PinDotClearSpring,
            )
        }
    }
    val dotFill by animateColorAsState(
        targetValue = when {
            hasError -> colors.error.copy(alpha = 0.35f)
            filled -> colors.crimson
            else -> colors.surface2
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = 120),
        label = "lockPinDotFill",
    )
    val dotBorder by animateColorAsState(
        targetValue = when {
            hasError -> colors.error.copy(alpha = 0.75f)
            filled -> colors.crimson
            else -> colors.hairline
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = 120),
        label = "lockPinDotBorder",
    )
    Box(
        modifier = Modifier
            .size(12.dp)
            .ravenMotionFrameRate(active = dotScale.isRunning, withLayer = false)
            .graphicsLayer {
                val s = dotScale.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(dotFill)
            .border(0.5.dp, dotBorder, CircleShape),
    )
}

@Composable
private fun PinPadButton(
    label: String,
    enabled: Boolean,
    accent: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val colorAnimDuration = if (isPressed) 60 else 150
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surface1
            accent && isPressed -> colors.crimson.copy(alpha = 0.28f)
            accent -> colors.crimson.copy(alpha = 0.16f)
            isPressed -> colors.surface3
            else -> colors.surface2
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = colorAnimDuration),
        label = "pinPadBg",
    )
    val fg by animateColorAsState(
        targetValue = when {
            !enabled -> colors.inkTertiary
            accent -> colors.crimson
            else -> colors.inkPrimary
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = 120),
        label = "pinPadFg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.hairline
            accent && isPressed -> colors.crimson.copy(alpha = 0.72f)
            accent -> colors.crimson.copy(alpha = 0.35f)
            isPressed -> colors.rimHighlight
            else -> colors.hairline
        },
        animationSpec = if (motionReduced) snap() else tween(durationMillis = colorAnimDuration),
        label = "pinPadBorder",
    )
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 64.dp, minHeight = 64.dp)
            .size(68.dp)
            .ravenMotionFrameRate(active = isPressed && !motionReduced)
            .ravenSpringPress(
                interactionSource = interactionSource,
                pressedScale = PIN_PAD_PRESSED_SCALE,
                enabled = enabled,
            )
            .clip(CircleShape)
            .background(bg)
            .ravenInteractiveLight(
                interactionSource = interactionSource,
                shape = CircleShape,
                enabled = enabled,
                glowColor = if (accent) colors.accentGlow else colors.interactiveGlow,
            )
            .border(0.5.dp, borderColor, CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                contentDescription = pinPadContentDescription(label)
            },
        contentAlignment = Alignment.Center,
    ) {
        PinPadGlyph(label, fg)
    }
}

private fun pinPadContentDescription(label: String): String = when (label) {
    "DEL" -> "退格"
    "OK" -> "确认解锁"
    else -> "数字 $label"
}

@Composable
private fun PinPadGlyph(label: String, fg: Color) {
    when (label) {
        "DEL" -> Icon(
            imageVector = RavenIcons.AutoMirrored.Backspace,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(22.dp),
        )
        "OK" -> Icon(
            imageVector = RavenIcons.Outlined.Check,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(24.dp),
        )
        else -> Text(
            text = label,
            style = RavenTabularTextStyle.copy(
                fontSize = 24.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = fg,
        )
    }
}

private val PinKeyRows = listOf(
    listOf("1", "2", "3"),
    listOf("4", "5", "6"),
    listOf("7", "8", "9"),
    listOf("DEL", "0", "OK"),
)

@Composable
internal fun PinLockKeyboard(
    pinLength: Int,
    minPinLength: Int,
    maxPinLength: Int,
    enabled: Boolean,
    onKeyPressed: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        PinKeyRows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                row.forEach { key ->
                    val enabledKey = enabled && when (key) {
                        "DEL" -> pinLength > 0
                        "OK" -> pinLength >= minPinLength
                        else -> pinLength < maxPinLength
                    }
                    PinPadButton(key, enabledKey, accent = key == "OK", onClick = { onKeyPressed(key) })
                }
            }
        }
    }
}
