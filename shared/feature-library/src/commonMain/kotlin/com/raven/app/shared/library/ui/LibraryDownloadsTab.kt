package com.raven.app.shared.library.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.raven.app.shared.bridge.CbzInspectModel
import com.raven.app.shared.designsystem.component.RavenEmptyState
import com.raven.app.shared.designsystem.component.RavenListItem
import com.raven.app.shared.designsystem.component.RavenSecondaryButton
import com.raven.app.shared.designsystem.component.RavenSectionHeader
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.component.RavenSurfaceCard
import com.raven.app.shared.designsystem.component.RavenSwitchRow
import com.raven.app.shared.designsystem.component.RavenTagBadge
import com.raven.app.shared.designsystem.component.RavenTextButton
import com.raven.app.shared.designsystem.component.RavenTextField
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.tabular
import com.raven.app.shared.library.model.DownloadItemState
import com.raven.app.shared.library.model.DownloadStatus
import com.raven.app.shared.library.model.SubscriptionSummary
import com.raven.app.shared.library.state.LibraryUiState
import kotlin.math.roundToInt

/** Offline downloads queue with pause/resume/retry, pinned-keep immunity, and CBZ inspector. */
@Composable
internal fun DownloadsTabContent(
    state: LibraryUiState,
    actions: LibraryActions,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item {
            RavenSectionHeader(
                title = "离线下载",
                subtitle = "共 ${state.downloads.size} 项 · 保留锁定 ${state.stats.downloadPinnedCount} 项",
                actionLabel = "清理已完成",
                onAction = actions.onCleanupCompleted,
            )
        }
        item { CbzInspectCard(state.cbzInspectPath, state.lastCbzInspect, actions.onInspectCbz) }
        if (state.downloads.isEmpty()) {
            item {
                RavenEmptyState(
                    title = "下载队列为空",
                    message = "离线缓存的视频、漫画、音频和小说将在此集中管理。",
                    icon = RavenIcons.Downloads,
                )
            }
        } else {
            items(state.downloads, key = { it.id }) { item ->
                DownloadItemCard(item = item, actions = actions)
            }
        }
    }
}

@Composable
private fun DownloadItemCard(item: DownloadItemState, actions: LibraryActions) {
    val colors = LocalRavenColors.current
    val percent = (item.progress.coerceIn(0f, 1f) * 100f).roundToInt()
    val tone = when (item.status) {
        DownloadStatus.COMPLETED -> RavenStatusTone.SUCCESS
        DownloadStatus.FAILED -> RavenStatusTone.ERROR
        DownloadStatus.PAUSED -> RavenStatusTone.WARNING
        DownloadStatus.RUNNING -> RavenStatusTone.BRAND
        DownloadStatus.QUEUED -> RavenStatusTone.NEUTRAL
    }
    RavenSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight)) {
                Text(text = item.title, style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                Text(
                    text = "${item.siteId} · ${item.kind.label} · ${item.sourceRoot} · $percent%",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.inkSecondary,
                )
            }
            RavenStatusPill(text = item.status.label, tone = tone)
        }
        DownloadActionRow(item = item, actions = actions)
        RavenSwitchRow(
            title = "保留锁定（禁止自动清理）",
            checked = item.pinnedKeep,
            onCheckedChange = { actions.onTogglePinnedKeep(item.id, it) },
        )
    }
}

@Composable
private fun DownloadActionRow(item: DownloadItemState, actions: LibraryActions) {
    Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline), verticalAlignment = Alignment.CenterVertically) {
        if (item.status == DownloadStatus.RUNNING || item.status == DownloadStatus.QUEUED) {
            RavenTextButton(text = "暂停", onClick = { actions.onPauseDownload(item.id) })
        }
        if (item.status == DownloadStatus.PAUSED) {
            RavenTextButton(text = "继续", onClick = { actions.onResumeDownload(item.id) })
        }
        if (item.status == DownloadStatus.FAILED) {
            RavenTextButton(text = "重试", onClick = { actions.onRetryDownload(item.id) })
        }
        if (item.pinnedKeep) {
            RavenTagBadge(text = "PINNED", emphasized = true)
        }
    }
}

@Composable
private fun CbzInspectCard(
    lastPath: String?,
    result: CbzInspectModel?,
    onInspect: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    var path by remember { mutableStateOf(lastPath.orEmpty()) }
    RavenSurfaceCard(bordered = true) {
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
            Text(text = "CBZ 离线校验", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline), verticalAlignment = Alignment.CenterVertically) {
                RavenTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = "本地 CBZ 路径",
                    modifier = Modifier.weight(1f),
                )
                RavenSecondaryButton(text = "校验", onClick = { onInspect(path) })
            }
            if (result != null) {
                Text(
                    text = "页数 ${result.pageCount} · ${result.totalBytes} B · SHA-256 ${result.bookSha256.take(16)}…",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.inkSecondary,
                )
            }
        }
    }
}

/** Subscriptions feed tab with unread counters and one-tap mark-read controls. */
@Composable
internal fun SubscriptionsTabContent(
    state: LibraryUiState,
    actions: LibraryActions,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item {
            RavenSectionHeader(
                title = "订阅动态",
                subtitle = "未读 ${state.stats.unreadSubscriptionCount} 条",
                actionLabel = "全部已读",
                onAction = actions.onMarkAllSubscriptionsRead,
            )
        }
        if (state.subscriptions.isEmpty()) {
            item {
                RavenEmptyState(
                    title = "暂无订阅",
                    message = "关注作者或系列后，更新数量会实时汇总于此。",
                    icon = RavenIcons.BookmarkBorder,
                )
            }
        } else {
            items(state.subscriptions, key = { it.id }) { sub ->
                SubscriptionCard(sub = sub, onMarkRead = { actions.onMarkSubscriptionRead(sub.id) })
            }
        }
    }
}

@Composable
private fun SubscriptionCard(sub: SubscriptionSummary, onMarkRead: () -> Unit) {
    RavenSurfaceCard {
        RavenListItem(
            title = sub.title,
            subtitle = "${sub.siteId} · 更新时间戳 ${sub.lastUpdatedMs}",
            leadingIcon = RavenIcons.Bookmark,
            trailingContent = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (sub.unreadCount > 0) {
                        RavenStatusPill(text = "${sub.unreadCount} 未读", tone = RavenStatusTone.BRAND)
                        RavenTextButton(text = "已读", onClick = onMarkRead)
                    } else {
                        RavenStatusPill(text = "已读", tone = RavenStatusTone.NEUTRAL)
                    }
                }
            },
        )
    }
}
