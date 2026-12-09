package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.reader.UpscaleModelEntry
import com.raven.app.core.media.reader.UpscaleModelState

/**
 * State and callbacks of the AI upscale model row.
 *
 * The settings screen owns the [UpscaleModelViewModel]; every layer below it only receives this
 * snapshot, so no non-screen composable has to hold a ViewModel.
 */
internal data class UpscaleModelRowState(
    val state: UpscaleModelState,
    val model: UpscaleModelEntry?,
    val onDownload: () -> Unit,
    val onDelete: () -> Unit,
)

@Composable
internal fun AiUpscaleModelRow(upscale: UpscaleModelRowState) {
    val state = upscale.state
    val model = upscale.model ?: return
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("settings_ai_upscale_model"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Memory,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "AI 超分模型（按需下载）",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                )
                Text(
                    text = statusText(state, model),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
            RavenTextButton(
                text = actionLabel(state),
                onClick = {
                    when (state) {
                        is UpscaleModelState.Ready, is UpscaleModelState.Downloading -> upscale.onDelete()
                        else -> upscale.onDownload()
                    }
                },
                size = RavenButtonSize.Small,
                modifier = Modifier.testTag("settings_ai_upscale_action"),
            )
        }
        val downloading = state as? UpscaleModelState.Downloading
        if (downloading != null) {
            Spacer(modifier = Modifier.height(2.dp))
            RavenCrimsonProgressBar(
                fraction = downloading.downloadedBytes.toFloat() /
                    downloading.totalBytes.coerceAtLeast(1L).toFloat(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(
            text = "模型不打包进 APK，下载后保存在应用私有目录并校验 SHA-256；未下载时 2x 自动回退经典算法。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkTertiary,
        )
    }
}

private fun actionLabel(state: UpscaleModelState): String = when (state) {
    is UpscaleModelState.Ready -> "删除"
    is UpscaleModelState.Downloading -> "取消"
    is UpscaleModelState.Failed -> "重试"
    UpscaleModelState.NotDownloaded -> "下载"
}

private fun statusText(state: UpscaleModelState, model: UpscaleModelEntry): String = when (state) {
    is UpscaleModelState.Ready -> "已就绪 · ${model.displayName} · ${model.license}"
    is UpscaleModelState.Downloading -> "下载中 ${percent(state)}% · ${model.displayName}"
    is UpscaleModelState.Failed -> "下载失败：${state.message}"
    UpscaleModelState.NotDownloaded ->
        "${model.displayName} · ${megabytes(model.sizeBytes)} MB · ${model.description}"
}

private fun percent(state: UpscaleModelState.Downloading): Int {
    val total = state.totalBytes.coerceAtLeast(1L)
    return ((state.downloadedBytes * 100L) / total).toInt().coerceIn(0, 100)
}

private fun megabytes(bytes: Long): String = "%.1f".format(bytes / (1024.0 * 1024.0))
