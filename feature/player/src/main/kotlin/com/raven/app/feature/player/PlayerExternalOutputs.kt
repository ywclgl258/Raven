package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.VideoStream

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerDownloadSheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onEnqueue: (VideoStream?, String) -> Unit,
) {
    val candidates = remember(uiState.detail, uiState.availableStreams) {
        uiState.detail?.downloadStreams.orEmpty().ifEmpty { uiState.availableStreams }
    }
    var groupName by remember { mutableStateOf("") }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "下载离线视频",
        subtitle = if (uiState.isOfflineDownloaded) "该视频已有离线版本，可下载其他清晰度" else "选择要下载的视频清晰度",
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_DOWNLOAD_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenTextField(
                value = groupName,
                onValueChange = { groupName = it },
                label = { Text("下载分组（可选）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            RavenGroupedSection(title = "选择清晰度") {
                if (candidates.isEmpty()) {
                    RavenGroupedRow(
                        title = "按默认偏好清晰度加入下载",
                        icon = RavenIcons.Outlined.Download,
                        onClick = { onEnqueue(null, groupName) },
                    )
                } else {
                    candidates.forEachIndexed { index, stream ->
                        if (index > 0) RavenGroupedDivider(insetWithIcon = true)
                        val label = stream.label.ifBlank { stream.quality.ifBlank { "默认清晰度" } }
                        RavenGroupedRow(
                            title = label,
                            subtitle = if (stream.isHls) "HLS 流媒体离线缓存" else "MP4 完整缓存（支持进度条缩略图预览）",
                            icon = RavenIcons.Outlined.Download,
                            showChevron = true,
                            onClick = { onEnqueue(stream, groupName) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerExternalPlayersSheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "站外播放与原网页",
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_EXTERNAL_SHEET),
    ) {
        RavenGroupedSection {
            var renderedCount = 0
            uiState.externalPlayers.forEach { link ->
                if (renderedCount > 0) RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = link.label.ifBlank { link.provider.ifBlank { "站外播放器" } },
                    subtitle = link.provider.takeIf { it.isNotBlank() && it != link.label },
                    icon = RavenIcons.AutoMirrored.OpenInNew,
                    showChevron = true,
                    onClick = { onOpenUrl(link.url) },
                )
                renderedCount++
            }
            if (uiState.url.startsWith("http", ignoreCase = true)) {
                if (renderedCount > 0) RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "在浏览器中打开原网页",
                    subtitle = uiState.url,
                    icon = RavenIcons.AutoMirrored.OpenInNew,
                    showChevron = true,
                    onClick = { onOpenUrl(uiState.url) },
                )
                renderedCount++
            }
            if (renderedCount == 0) {
                RavenGroupedRow(
                    title = "当前视频没有可用的外部链接",
                    enabled = false,
                )
            }
        }
    }
}
