package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenVisualHud
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlin.math.roundToInt

@Composable
internal fun PlayerGestureReadout(displayedHud: PlayerGestureHudState, visible: Boolean) {
    val colors = LocalRavenColors.current
    when (val active = displayedHud) {
        PlayerGestureHudState.Hidden -> Unit
        is PlayerGestureHudState.Seek -> {
            val progress = if (active.durationMs > 0L) {
                (active.targetMs.toFloat() / active.durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val icon = if (active.deltaMs >= 0L) {
                RavenIcons.Filled.FastForward
            } else {
                RavenIcons.Filled.FastRewind
            }
            val label = "${RavenFormatters.formatDurationMs(active.targetMs)} / " +
                "${RavenFormatters.formatDurationMs(active.durationMs)} " +
                "(${formatSignedSecondsDelta(active.deltaMs)})"
            RavenVisualHud(
                visible = visible,
                icon = icon,
                label = label,
                progress = progress,
                accentColor = colors.crimson,
            )
        }
        is PlayerGestureHudState.Brightness -> {
            val percent = (active.fraction.coerceIn(0f, 1f) * 100f).roundToInt()
            val icon = when {
                percent <= 30 -> RavenIcons.Outlined.BrightnessLow
                percent <= 70 -> RavenIcons.Outlined.BrightnessMedium
                else -> RavenIcons.Outlined.BrightnessHigh
            }
            RavenVisualHud(
                visible = visible,
                icon = icon,
                label = "$percent%",
                progress = active.fraction,
                accentColor = colors.inkPrimary,
            )
        }
        is PlayerGestureHudState.Volume -> {
            val percent = (active.fraction.coerceIn(0f, 1f) * 100f).roundToInt()
            val icon = when {
                percent == 0 -> RavenIcons.AutoMirrored.VolumeOff
                percent <= 45 -> RavenIcons.AutoMirrored.VolumeDown
                else -> RavenIcons.AutoMirrored.VolumeUp
            }
            RavenVisualHud(
                visible = visible,
                icon = icon,
                label = "$percent%",
                progress = active.fraction,
                accentColor = colors.inkPrimary,
            )
        }
        is PlayerGestureHudState.DoubleTapSkip -> {
            val icon = if (active.forward) {
                RavenIcons.Filled.FastForward
            } else {
                RavenIcons.Filled.FastRewind
            }
            val prefix = if (active.forward) "+" else "-"
            RavenVisualHud(
                visible = visible,
                icon = icon,
                label = "${prefix}${active.stepSeconds}s",
                progress = null,
                accentColor = colors.crimson,
            )
        }
    }
}
