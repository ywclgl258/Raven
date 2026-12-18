package com.raven.app.feature.library

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind

private class DownloadMenuAction(val title: String, val icon: ImageVector, val action: () -> Unit, val chevron: Boolean = false)

/** 下载队列菜单的动作回调集合：把 9 个可空回调收成一个参数对象，避免超长参数列表。 */
internal data class DownloadQueueCallbacks(
    val onOpenOffline: (() -> Unit)? = null,
    val onPause: (() -> Unit)? = null,
    val onResume: (() -> Unit)? = null,
    val onRetry: (() -> Unit)? = null,
    val onPrioritize: (() -> Unit)? = null,
    val onMoveUp: (() -> Unit)? = null,
    val onMoveDown: (() -> Unit)? = null,
    val onInspectIntegrity: (() -> Unit)? = null,
    val onUpscale: (() -> Unit)? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadQueueActions(
    item: DownloadItem,
    callbacks: DownloadQueueCallbacks,
    onEditGroup: () -> Unit,
    onEditMetadata: () -> Unit,
    onDismiss: () -> Unit,
) {
    RavenGroupedSection {
        val video = item.kind == DownloadKind.VIDEO
        val actions = listOfNotNull(
            callbacks.onOpenOffline?.let { DownloadMenuAction("离线打开", RavenIcons.Outlined.OfflinePin, it, chevron = true) },
            callbacks.onPause?.let { DownloadMenuAction("暂停下载", RavenIcons.Outlined.Pause, it) },
            callbacks.onResume?.let { DownloadMenuAction("继续下载", RavenIcons.Outlined.PlayArrow, it) },
            callbacks.onRetry?.let { DownloadMenuAction("立即重试", RavenIcons.Outlined.Refresh, it) },
            callbacks.onPrioritize?.let { DownloadMenuAction("置顶优先下载", RavenIcons.Outlined.VerticalAlignTop, it) },
            callbacks.onMoveUp?.let { DownloadMenuAction(if (video) "上移一位" else "提高队列优先级", RavenIcons.Outlined.KeyboardArrowUp, it) },
            callbacks.onMoveDown?.let { DownloadMenuAction(if (video) "下移一位" else "降低队列优先级", RavenIcons.Outlined.KeyboardArrowDown, it) },
        )
        actions.forEachIndexed { index, action ->
            if (index > 0) RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(title = action.title, icon = action.icon, showChevron = action.chevron, onClick = {
                onDismiss()
                action.action()
            })
        }
        if (actions.isNotEmpty()) RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "设置分组",
            value = item.groupName.ifBlank { "未分组" },
            icon = RavenIcons.Outlined.Folder,
            showChevron = true,
            onClick = {
                onDismiss()
                onEditGroup()
            },
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "编辑标签与作者",
            subtitle = "自定义作品标签与作者，用于筛选和搜索",
            icon = RavenIcons.Outlined.Tag,
            showChevron = true,
            onClick = {
                onDismiss()
                onEditMetadata()
            },
            modifier = Modifier.testTag("download_edit_metadata_row"),
        )
        DownloadQueueIntegrityActions(callbacks = callbacks, onDismiss = onDismiss)
    }
}

/** 完整性校验与超分两个可选入口；两者都不可用时不渲染任何行。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadQueueIntegrityActions(
    callbacks: DownloadQueueCallbacks,
    onDismiss: () -> Unit,
) {
    val onInspectIntegrity = callbacks.onInspectIntegrity
    val onUpscale = callbacks.onUpscale
    if (onInspectIntegrity != null) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "检查完整性与修复缺页",
            subtitle = "逐页校验已下载图片是否缺失或损坏",
            icon = RavenIcons.Outlined.Verified,
            showChevron = true,
            onClick = {
                onDismiss()
                onInspectIntegrity()
            },
            modifier = Modifier.testTag("download_inspect_integrity_row"),
        )
    }
    if (onUpscale != null) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "超分处理",
            subtitle = "离线逐页 AI 超分并缓存，之后阅读即时高清、无滑动卡顿",
            icon = RavenIcons.Outlined.HighQuality,
            showChevron = true,
            onClick = {
                onDismiss()
                onUpscale()
            },
            modifier = Modifier.testTag("download_upscale_row"),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadFileActions(
    item: DownloadItem,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    onTogglePinnedKeep: () -> Unit,
    onCancelQueued: (() -> Unit)?,
) {
    RavenGroupedSection {
        RavenGroupedRow(
            title = if (item.pinnedKeep) "取消保留" else "保留此下载",
            subtitle = "批量清理与自动清理时默认跳过已标记保留的下载",
            icon = if (item.pinnedKeep) RavenIcons.Filled.Lock else RavenIcons.Outlined.Lock,
            onClick = {
                onDismiss()
                onTogglePinnedKeep()
            },
        )
        if (onCancelQueued != null) {
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "取消排队",
                subtitle = "移出进行中队列，保留已下载缓存以便后续重试",
                icon = RavenIcons.Outlined.Cancel,
                onClick = {
                    onDismiss()
                    onCancelQueued()
                },
            )
        }
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "删除下载与缓存文件",
            icon = RavenIcons.Outlined.DeleteOutline,
            destructive = true,
            onClick = {
                onDismiss()
                onDelete()
            },
        )
    }
}

/** 下载页 Sheet 层：条目操作、分组编辑、图集完整性审计与已下载条目打开逻辑。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadItemActionSheet(
    item: DownloadItem,
    siteLabel: String,
    queueCallbacks: DownloadQueueCallbacks,
    sheetActions: DownloadItemSheetActions,
) {
    val onDismiss = sheetActions.onDismiss
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = item.title,
        subtitle = "$siteLabel · ${item.status.displayLabel()}",
        modifier = Modifier.testTag("download_item_sheet"),
    ) {
        Column(
            modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DownloadQueueActions(
                item = item,
                callbacks = queueCallbacks,
                onEditGroup = sheetActions.onEditGroup,
                onEditMetadata = sheetActions.onEditMetadata,
                onDismiss = onDismiss,
            )

            DownloadFileActions(
                item = item,
                onDelete = sheetActions.onDelete,
                onDismiss = onDismiss,
                onTogglePinnedKeep = sheetActions.onTogglePinnedKeep,
                onCancelQueued = sheetActions.onCancelQueued,
            )
        }
    }
}

private val offlineDownloadOpeners: Map<DownloadKind, (LibraryNavigator, DownloadItem) -> Unit> = mapOf(
    DownloadKind.VIDEO to { navigator, item ->
        navigator.openVideo(
            siteId = item.siteId,
            mediaId = item.mediaId,
            url = item.url,
            title = item.title,
            coverUrl = item.coverUrl,
            offlineOnly = true,
            autoplay = false,
        )
    },
    DownloadKind.AUDIO to { navigator, item ->
        navigator.openAudioWork(
            siteId = item.siteId,
            mediaId = item.mediaId,
            url = item.url,
            title = item.title,
            coverUrl = item.coverUrl,
            offlineOnly = true,
        )
    },
    DownloadKind.NOVEL to { navigator, item ->
        navigator.openNovel(
            siteId = item.siteId,
            mediaId = item.mediaId,
            url = item.url,
            title = item.title,
            coverUrl = item.coverUrl,
            offlineOnly = true,
        )
    },
    DownloadKind.COMIC to { navigator, item ->
        navigator.openGallery(siteId = item.siteId, mediaId = item.mediaId, url = item.url, offlineOnly = true)
    },
    DownloadKind.PHOTO to { navigator, item ->
        navigator.openGallery(siteId = item.siteId, mediaId = item.mediaId, url = item.url, offlineOnly = true)
    },
)

internal fun openDownloadedItem(navigator: LibraryNavigator, item: DownloadItem) {
    offlineDownloadOpeners.getValue(item.kind)(navigator, item)
}
