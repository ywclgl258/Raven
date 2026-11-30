package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.network.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class SeriesFollowRow(
    val follow: SeriesFollow,
    val unread: List<UpdateInboxItem>,
) {
    val key: String get() = "${follow.siteId.value}:${follow.seriesId}"
    val updatedAt: Long get() = unread.maxOfOrNull { it.discoveredAt } ?: follow.lastCheckedAt ?: follow.createdAt
}

internal class SeriesFollowWorkbenchViewModel(
    private val subscriptions: SubscriptionRepository,
    private val preferences: PreferencesRepository,
    private val downloads: LibraryDownloadGateway,
    private val network: NetworkMonitor,
    private val dispatchers: AppDispatchers,
) : ViewModel() {
    val rows = combine(subscriptions.observeSeriesFollows(), subscriptions.observeInbox()) { follows, inbox ->
        val unreadBySource = inbox.asSequence()
            .filter { it.sourceKind == InboxSourceKind.SERIES_FOLLOW && !it.isRead }
            .groupBy { it.sourceId }
        follows.map { follow ->
            val unread = unreadBySource["${follow.siteId.value}:${follow.seriesId}"].orEmpty()
            SeriesFollowRow(follow, unread.sortedBy { it.discoveredAt })
        }.sortedWith(compareByDescending<SeriesFollowRow> { it.unread.size }.thenByDescending { it.updatedAt })
    }.flowOn(dispatchers.default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val message = MutableStateFlow<String?>(null)

    fun cacheUnread(row: SeriesFollowRow) = doAction {
        if (preferences.currentSettings().downloadUnmeteredOnly && network.isMetered.value) {
            message.value = "请连接非计费网络后再缓存新话。"
            return@doAction
        }
        val unread = subscriptions.observeInboxBySource(InboxSourceKind.SERIES_FOLLOW, row.key).first()
            .filterNot { it.isRead }
            .map { it.item }
        if (unread.isEmpty()) return@doAction
        downloads.enqueueBatch(unread, groupName = row.follow.title)
        message.value = "已将 ${unread.size} 话加入下载队列。"
    }

    fun setAutoDownload(follow: SeriesFollow, enabled: Boolean) = doAction {
        subscriptions.setSeriesAutoDownload(follow.siteId, follow.seriesId, enabled)
    }

    fun markRead(inboxItemId: String) = doAction {
        subscriptions.markRead(inboxItemId)
    }

    fun unfollow(follow: SeriesFollow) = doAction {
        subscriptions.unfollowSeries(follow.siteId, follow.seriesId)
        message.value = "已取消追更「${follow.title}」"
    }

    private fun doAction(block: suspend () -> Unit) {
        viewModelScope.launch(dispatchers.io) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message.value = "追更操作未完成，请重试。"
            }
        }
    }
}

internal fun LazyListScope.seriesFollowWorkbench(
    rows: List<SeriesFollowRow>,
    message: String?,
    navigator: LibraryNavigator,
    viewModel: SeriesFollowWorkbenchViewModel,
) {
    if (message != null) item(key = "series_follow_feedback") {
        LibraryFeedbackBanner(
            message = message,
            tone = RavenStatusTone.ACCENT,
            onDismiss = { viewModel.message.value = null },
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    if (rows.isEmpty()) item(key = "series_follow_empty") {
        RavenGroupedSection(title = "连载追更", modifier = Modifier.padding(horizontal = 16.dp)) {
            RavenGroupedRow(title = "暂无追更作品", subtitle = "在连载详情页点「追更」，新话会出现在这里。")
        }
    }
    items(rows, key = { "series_follow_${it.key}" }) { row ->
        SeriesFollowCard(row, navigator, viewModel)
    }
}

@Composable
private fun SeriesFollowCard(
    row: SeriesFollowRow,
    navigator: LibraryNavigator,
    viewModel: SeriesFollowWorkbenchViewModel,
) {
    val next = row.unread.firstOrNull()
    var confirmUnfollow by remember(row.key) { mutableStateOf(false) }

    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RavenGroupedSection(title = row.follow.title) {
            if (next != null) {
                RavenGroupedRow(
                    title = "续读下一未读话",
                    subtitle = next.item.title,
                    value = "${row.unread.size} 话未读",
                    showChevron = true,
                    onClick = {
                        viewModel.markRead(next.id)
                        navigator.openInboxItem(next)
                    },
                )
                RavenGroupedDivider()
                RavenGroupedRow(title = "缓存全部未读新话", onClick = { viewModel.cacheUnread(row) })
                RavenGroupedDivider()
            } else {
                RavenGroupedRow(title = "暂无未读新话")
                RavenGroupedDivider()
            }
            RavenGroupedRow(
                title = "查看连载目录",
                subtitle = if (row.follow.lastCheckedAt != null) {
                    "上次检查 · ${formatRelativeTime(row.follow.lastCheckedAt ?: 0L)}"
                } else {
                    "进入作品详情与完整章节目录"
                },
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                showChevron = true,
                onClick = {
                    navigator.openGallery(
                        siteId = row.follow.siteId,
                        mediaId = row.follow.seriesId,
                        url = row.follow.url,
                    )
                },
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedSwitchRow(
                title = "自动预缓存新话",
                checked = row.follow.autoDownload,
                onCheckedChange = { viewModel.setAutoDownload(row.follow, it) },
            )
            RavenGroupedDivider()
            RavenGroupedRow(
                title = "取消追更",
                icon = Icons.Outlined.DeleteOutline,
                destructive = true,
                onClick = { confirmUnfollow = true },
            )
        }
    }

    if (confirmUnfollow) {
        RavenConfirmDialog(
            onDismissRequest = { confirmUnfollow = false },
            title = "取消追更「${row.follow.title}」？",
            message = "将停止检测该连载的新话更新，并清理其未读收件箱记录（不会删除已下载章节）。",
            confirmLabel = "取消追更",
            destructive = true,
            onConfirm = {
                confirmUnfollow = false
                viewModel.unfollow(row.follow)
            },
        )
    }
}
