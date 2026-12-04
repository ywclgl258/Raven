package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle

@Composable
internal fun ReleaseNotes(release: RavenReleaseInfo) {
    val colors = LocalRavenColors.current
    if (release.releaseNotes.isNotBlank()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RavenShapes.CardShape)
                .background(colors.surface1)
                .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "更新日志",
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkSecondary,
            )
            Text(
                text = release.releaseNotes,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkPrimary,
            )
        }
    }
}

@Composable
internal fun UpdateDownloadStatus(state: UpdateUiState.Available, progress: UpdateDownloadProgress?) {
    val colors = LocalRavenColors.current
    if (state.isDownloading && progress != null) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "正在下载并准备校验签名…",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
                Text(
                    text = "${RavenFormatters.formatByteSize(progress.downloadedBytes)} / ${RavenFormatters.formatByteSize(progress.totalBytes)}",
                    style = RavenTabularMediumTextStyle,
                    color = colors.inkPrimary,
                )
            }
            RavenLinearProgress(
                progress = { progress.fraction },
                color = colors.crimson,
                trackColor = colors.surface3,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
