package com.raven.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenMorphIconButton
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.media.playback.AudioPlaybackState

@Composable
internal fun AudioMiniBarContentRow(
    playback: AudioPlaybackState,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenImage(
            url = playback.coverUrl,
            siteId = playback.siteId,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(width = 48.dp, height = 40.dp)
                .clip(RavenShapes.ControlShape)
                .border(0.5.dp, colors.hairline, RavenShapes.ControlShape),
        )
        Spacer(modifier = Modifier.width(10.dp))
        AudioMiniBarLabels(playback, Modifier.weight(1f))
        Spacer(modifier = Modifier.width(4.dp))
        RavenMorphIconButton(
            glyph = if (playback.isPlaying) RavenMorphIcons.Pause else RavenMorphIcons.Play,
            contentDescription = if (playback.isPlaying) "暂停音声" else "继续播放音声",
            tint = colors.crimson,
            containerColor = colors.crimson.copy(alpha = 0.14f),
            iconSize = 18.dp,
            onClick = onTogglePlayPause,
        )
        RavenMorphIconButton(
            glyph = RavenMorphIcons.Close,
            contentDescription = "关闭音声播放",
            tint = colors.inkSecondary,
            iconSize = 16.dp,
            onClick = onStop,
        )
    }
}

@Composable
private fun AudioMiniBarLabels(playback: AudioPlaybackState, modifier: Modifier) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = playback.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val sub = playback.currentTrackLabel
        val statusLabel = when {
            playback.isBuffering -> "缓冲中 · $sub"
            sub == playback.title && playback.isPlaying -> "音声播放中"
            sub == playback.title -> "音声已暂停"
            else -> "音声 · $sub"
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (playback.isPlaying) colors.crimson else colors.inkTertiary),
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun AudioMiniBarProgressStrip(
    positionMs: Long,
    durationMs: Long,
) {
    val colors = LocalRavenColors.current
    if (durationMs > 0L) {
        RavenCrimsonProgressBar(
            fraction = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f),
            modifier = Modifier.fillMaxWidth(),
            trackHeight = 2.5.dp,
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(colors.hairline),
        )
    }
}
