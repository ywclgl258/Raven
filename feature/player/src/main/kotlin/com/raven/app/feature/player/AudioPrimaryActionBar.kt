package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCompactBanner
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun AudioPrimaryActionBar(
    ui: AudioWorkUiState,
    onPrimaryPlayPause: () -> Unit,
    onRestartFromBeginning: () -> Unit,
) {
    val hasStreams = ui.tracks.isNotEmpty()
    val isActive = ui.isLoadedWorkActive
    val isPlaying = isActive && (ui.playback?.isPlaying == true)
    val savedResume = ui.savedResume

    val primaryText = when {
        isPlaying -> "暂停播放"
        isActive -> "继续播放"
        savedResume != null -> {
            val pos = RavenFormatters.formatDurationMs(savedResume.positionMs)
            "继续收听 · 第 ${savedResume.trackIndex + 1} 轨 $pos"
        }
        ui.tracks.size > 1 -> "开始播放 · ${ui.tracks.size} 轨"
        else -> "开始播放"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenPrimaryButton(
                text = primaryText,
                onClick = onPrimaryPlayPause,
                enabled = hasStreams || isActive,
                size = RavenButtonSize.Medium,
                variant = if (isPlaying) RavenPrimaryButtonVariant.Crimson else RavenPrimaryButtonVariant.Cta,
                leadingIcon = if (isPlaying) RavenIcons.Filled.Pause else RavenIcons.Filled.PlayArrow,
                modifier = Modifier.weight(1f),
            )
            if (!isActive && savedResume != null && hasStreams) {
                RavenSecondaryButton(
                    text = "从头",
                    onClick = onRestartFromBeginning,
                    size = RavenButtonSize.Medium,
                    variant = RavenSecondaryButtonVariant.Surface2,
                    leadingIcon = RavenIcons.Outlined.RestartAlt,
                )
            }
        }
        if (ui.hasOtherActiveAudio) {
            RavenCompactBanner(
                message = "其他作品正在后台播放 · 点击将切换至此作品",
                tone = RavenStatusTone.NEUTRAL,
                icon = RavenIcons.Outlined.Headphones,
            )
        }
    }
}
