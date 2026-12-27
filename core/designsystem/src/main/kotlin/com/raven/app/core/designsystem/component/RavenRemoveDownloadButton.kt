package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind

@Composable
fun RavenRemoveDownloadButton(
    item: DownloadItem,
    onDelete: (DownloadItem) -> Unit,
    stopPlayback: Boolean = false,
    showQuality: Boolean = false,
    enabled: Boolean = true,
) {
    var confirming by remember(item, stopPlayback) { mutableStateOf(false) }
    RavenDangerButton(
        text = if (showQuality) "删除离线下载（${item.quality.orEmpty().ifBlank { item.id }}）" else "删除离线下载",
        onClick = { confirming = true },
        modifier = Modifier.fillMaxWidth(),
        outlined = true,
        enabled = enabled,
    )
    if (confirming) {
        RavenConfirmDialog(
            title = "删除离线下载？",
            message = buildString {
                append("将删除《").append(item.title.ifBlank { item.mediaId }).append("》")
                item.quality?.takeIf { item.kind == DownloadKind.VIDEO && it.isNotBlank() }
                    ?.let { append("（$it）") }
                append("的离线文件，保留收藏、历史和进度。")
                if (item.pinnedKeep) append("\n此下载已设为保留，确认后仍会删除。")
                if (stopPlayback) append(if (item.kind == DownloadKind.VIDEO) "\n当前离线播放将停止并退出。" else "\n当前音声播放将停止。")
            },
            confirmLabel = "确认删除",
            destructive = true,
            confirmEnabled = enabled,
            onDismissRequest = { confirming = false },
            onConfirm = {
                confirming = false
                onDelete(item)
            },
        )
    }
}
