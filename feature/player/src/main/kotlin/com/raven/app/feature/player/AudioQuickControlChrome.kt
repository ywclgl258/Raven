package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioPlaybackState

/** 快速控制面板头部：封面 + 标题 + 播放状态行。 */
@Composable
internal fun AudioQuickHeaderRow(state: AudioPlaybackState) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RavenImage(
            url = state.coverUrl,
            siteId = state.siteId,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(56.dp)
                .clip(RavenShapes.ControlShape),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = state.title.ifBlank { "音声作品" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = state.quickStatusLine(),
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = if (state.isPlaying) colors.crimson else colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        RavenMorphIcon(
            glyph = if (state.isPlaying) RavenMorphIcons.VolumeOn else RavenMorphIcons.Play,
            size = 18.dp,
            tint = colors.crimson,
        )
    }
}

internal fun AudioPlaybackState.quickStatusLine(): String {
    val trackCount = trackLabels.size
    val statusPrefix = when {
        isBuffering -> "缓冲中 · "
        errorMessage != null -> "播放出错 · "
        else -> ""
    }
    val trackPart = if (trackCount > 1) "第 ${currentTrackIndex + 1} / $trackCount 轨 · " else ""
    return "$statusPrefix$trackPart$currentTrackLabel"
}

@Composable
internal fun AudioQuickSheetActions(
    dlsiteCode: String?,
    onOpenDetail: () -> Unit,
    onStop: () -> Unit,
) {
    var dlsiteSheetShown by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenSecondaryButton(
                text = "停止",
                onClick = onStop,
                variant = RavenSecondaryButtonVariant.Surface2,
                leadingIcon = RavenIcons.Filled.StopCircle,
            )
            RavenPrimaryButton(
                text = "查看作品详情",
                onClick = onOpenDetail,
                variant = RavenPrimaryButtonVariant.Cta,
                leadingIcon = RavenIcons.Outlined.Info,
                modifier = Modifier.weight(1f),
            )
        }
        if (dlsiteCode != null) {
            Spacer(modifier = Modifier.height(8.dp))
            RavenSecondaryButton(
                text = "DLsite 详情 · $dlsiteCode",
                onClick = { dlsiteSheetShown = true },
                variant = RavenSecondaryButtonVariant.Surface2,
                leadingIcon = RavenIcons.Outlined.Public,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (dlsiteSheetShown && dlsiteCode != null) {
        DlsiteDetailSheet(productCode = dlsiteCode, onDismiss = { dlsiteSheetShown = false })
    }
}
