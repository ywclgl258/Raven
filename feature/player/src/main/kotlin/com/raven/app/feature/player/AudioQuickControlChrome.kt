package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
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
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioPlaybackState

/** 快速控制面板头部：来源状态条 + 停止按钮 + 封面 + 标题 + 当前轨状态。 */
@Composable
internal fun AudioQuickHeaderRow(
    state: AudioPlaybackState,
    siteName: String,
    onStop: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        AudioQuickSourceStrip(siteName = siteName, isPlaying = state.isPlaying, onStop = onStop)
        Spacer(modifier = Modifier.height(2.dp))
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
                    .clip(RavenShapes.ControlShape)
                    .border(0.5.dp, colors.hairline, RavenShapes.ControlShape),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = state.title.ifBlank { "音声作品" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = state.quickStatusLine(),
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = if (state.isPlaying) colors.crimsonText else colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AudioQuickSourceStrip(
    siteName: String,
    isPlaying: Boolean,
    onStop: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (isPlaying) colors.crimson else colors.inkTertiary),
            )
            Text(
                text = quickSheetSubtitle(siteName),
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        RavenIconButton(onClick = onStop, contentDescription = "停止音声播放") {
            Icon(
                imageVector = RavenIcons.Outlined.StopCircle,
                contentDescription = null,
                tint = colors.inkSecondary,
            )
        }
    }
}

internal fun AudioPlaybackState.quickStatusLine(): String {
    val trackCount = trackLabels.size
    val statusPrefix = when {
        isBuffering -> "缓冲中 · "
        errorMessage != null -> "播放出错 · "
        else -> ""
    }
    val trackPart = if (trackCount > 1) "第 ${currentTrackIndex + 1}/$trackCount 轨 · " else ""
    return "$statusPrefix$trackPart$currentTrackLabel"
}

@Composable
internal fun AudioQuickSheetActions(
    dlsiteCode: String?,
    onOpenDetail: () -> Unit,
) {
    var dlsiteSheetShown by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenPrimaryButton(
            text = "完整详情",
            onClick = onOpenDetail,
            variant = RavenPrimaryButtonVariant.Cta,
            leadingIcon = RavenIcons.Outlined.Info,
            modifier = Modifier.weight(1f),
        )
        if (dlsiteCode != null) {
            RavenSecondaryButton(
                text = "DLsite",
                onClick = { dlsiteSheetShown = true },
                variant = RavenSecondaryButtonVariant.Surface2,
                leadingIcon = RavenIcons.Outlined.Public,
            )
        }
    }
    if (dlsiteSheetShown && dlsiteCode != null) {
        DlsiteDetailSheet(productCode = dlsiteCode, onDismiss = { dlsiteSheetShown = false })
    }
}
