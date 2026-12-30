package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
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
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SERIAL_RESUME_CHAPTER_PICK_NOTICE
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.provenChapterId
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.model.toResumeRecord
import com.raven.app.core.model.workId
import com.raven.app.core.network.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import com.raven.app.core.database.repository.observeSeriesFollows
import com.raven.app.core.database.repository.setSeriesAutoDownload
import com.raven.app.core.database.repository.unfollowSeries

/** Presentable follow state, in priority order: incomplete catalogue, new chapters, up to date. */
internal enum class SeriesFollowCardState { CATALOG_INCOMPLETE, NEW_CHAPTERS, UP_TO_DATE }

internal data class SeriesFollowRow(
    val follow: SeriesFollow,
    val unread: List<UpdateInboxItem>,
    val catalogIncomplete: Boolean = false,
    val unfinished: ReadingProgress? = null,
) {
    val key: String get() = "${follow.siteId.value}:${follow.seriesId}"
    val updatedAt: Long get() = unread.maxOfOrNull { it.discoveredAt } ?: follow.lastCheckedAt ?: follow.createdAt

    /** Next unread chapter in the inbox; opening it still marks that entry read. */
    val nextUnread: UpdateInboxItem? get() = unread.firstOrNull()

    val state: SeriesFollowCardState
        get() = when {
            catalogIncomplete -> SeriesFollowCardState.CATALOG_INCOMPLETE
            unread.isNotEmpty() -> SeriesFollowCardState.NEW_CHAPTERS
            else -> SeriesFollowCardState.UP_TO_DATE
        }
}

internal class SeriesFollowWorkbenchViewModel(
    private val subscriptions: SubscriptionRepository,
    private val preferences: PreferencesRepository,
    private val downloads: LibraryDownloadGateway,
    private val network: NetworkMonitor,
    private val dispatchers: AppDispatchers,
    private val history: HistoryRepository,
    private val catalogStatus: SeriesCatalogStatus = SeriesCatalogStatus(),
) : ViewModel() {
    fun observeRows(inbox: Flow<List<UpdateInboxItem>>) = combine(
        subscriptions.observeSeriesFollows(),
        inbox,
        catalogStatus.entries,
        history.observeReadingHistory(),
    ) { follows, items, incompleteEntries, readings ->
        if (follows.isEmpty()) return@combine emptyList()
        val latestByWork = readings.associateBy { it.siteId to it.workId }
        val sourceKeys = follows.map { seriesFollowSourceKey(it.siteId.value, it.seriesId) }
        checkNotNull(
            RustParsers.request(733, {
                text("SERIES_FOLLOW_ROWS")
                int(follows.size)
                follows.forEachIndexed { idx, follow ->
                    text(sourceKeys[idx])
                    flag(follow.lastCheckedAt != null)
                    long(follow.lastCheckedAt ?: 0L)
                    long(follow.createdAt)
                }
                int(items.size)
                items.forEach { item ->
                    flag(item.sourceKind == InboxSourceKind.SERIES_FOLLOW)
                    flag(item.isRead)
                    text(item.sourceId)
                    long(item.discoveredAt)
                }
            }) {
                val n = count(Int.SIZE_BYTES * 2)
                List(n) {
                    val followIndex = int()
                    require(followIndex in follows.indices)
                    val unread = indices(items.size).map { items[it] }
                    val follow = follows[followIndex]
                    val sourceKey = sourceKeys[followIndex]
                    SeriesFollowRow(
                        follow = follow,
                        unread = unread,
                        catalogIncomplete = incompleteEntries.marksIncomplete(sourceKey, follow.createdAt),
                        unfinished = unfinishedChapterFor(follow, latestByWork[follow.siteId to follow.seriesId]),
                    )
                }
            },
        ) { "Rust series follow rows (op 733) unavailable" }
    }.flowOn(dispatchers.default)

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
        catalogStatus.clear(seriesFollowSourceKey(follow.siteId.value, follow.seriesId), follow.createdAt)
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
    actions: SeriesFollowActions,
) {
    if (message != null) item(key = "series_follow_feedback") {
        LibraryFeedbackBanner(
            message = message,
            tone = RavenStatusTone.ACCENT,
            onDismiss = actions.clearMessage,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    if (rows.isEmpty()) item(key = "series_follow_empty") {
        RavenGroupedSection(title = "连载追更", modifier = Modifier.padding(horizontal = 16.dp)) {
            RavenGroupedRow(title = "暂无追更作品", subtitle = "在连载详情页点「追更」，新话会出现在这里。")
        }
    }
    items(rows, key = { "series_follow_${it.key}" }) { row ->
        SeriesFollowCard(row, navigator, actions)
    }
}

@Composable
private fun SeriesFollowCard(
    row: SeriesFollowRow,
    navigator: LibraryNavigator,
    actions: SeriesFollowActions,
) {
    var confirmUnfollow by remember(row.key) { mutableStateOf(false) }

    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RavenGroupedSection(title = row.follow.title) {
            SeriesFollowStateRow(row)
            RavenGroupedDivider()
            SeriesFollowResumeRows(row, navigator, actions)
            SeriesFollowCatalogRow(row, navigator)
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedSwitchRow(
                title = "自动预缓存新话",
                checked = row.follow.autoDownload,
                onCheckedChange = { actions.setAutoDownload(row.follow, it) },
            )
            RavenGroupedDivider()
            RavenGroupedRow(
                title = "取消追更",
                icon = RavenIcons.Outlined.DeleteOutline,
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
                actions.unfollow(row.follow)
            },
        )
    }
}

/**
 * The two independent actions on the card. 接着读 continues the unfinished chapter through the
 * shared reading-resume dispatch and never marks anything read; 打开未读新章 keeps the old
 * inbox-tap contract and marks only that entry read.
 */
@Composable
private fun SeriesFollowResumeRows(
    row: SeriesFollowRow,
    navigator: LibraryNavigator,
    actions: SeriesFollowActions,
) {
    val unfinished = row.unfinished
    val next = row.nextUnread
    if (unfinished != null) {
        // A record saved against the bare work id cannot name its chapter, so it opens the
        // directory: showing its page count would promise a page the reader never lands on.
        val chapterId = unfinished.toResumeRecord().provenChapterId()
        RavenGroupedRow(
            title = "接着读",
            subtitle = if (chapterId != null) {
                unfinished.title.ifBlank { "上次读到的章节" }
            } else {
                SERIAL_RESUME_CHAPTER_PICK_NOTICE
            },
            value = if (chapterId != null) "读到 ${unfinished.currentPage} 页" else null,
            showChevron = true,
            onClick = { navigator.openReadingResume(unfinished.toResumeRecord()) },
        )
        RavenGroupedDivider()
    }
    if (next != null) {
        RavenGroupedRow(
            title = "打开下一未读新章",
            subtitle = next.item.title,
            value = "${row.unread.size} 话未读",
            showChevron = true,
            onClick = { navigator.openSeriesNextUnread(next, actions.markRead) },
        )
        RavenGroupedDivider()
        RavenGroupedRow(title = "缓存全部未读新话", onClick = { actions.cacheUnread(row) })
        RavenGroupedDivider()
    }
}

/** Shows this check result: an incomplete catalogue, new chapters, or nothing new. */
@Composable
private fun SeriesFollowStateRow(row: SeriesFollowRow) {
    val colors = LocalRavenColors.current
    when (row.state) {
        SeriesFollowCardState.CATALOG_INCOMPLETE -> RavenGroupedRow(
            title = "本次目录不完整",
            subtitle = "阅读进度已保留，下次检查会重试。",
            icon = RavenIcons.Filled.WarningAmber,
            iconTint = colors.warning,
        )
        SeriesFollowCardState.NEW_CHAPTERS -> RavenGroupedRow(
            title = "有新章",
            subtitle = if (row.unfinished != null) "可续读原章，也可直接看新章。" else "打开下方章节即可阅读。",
            icon = RavenIcons.Filled.NotificationsActive,
            iconTint = colors.crimson,
            value = "${row.unread.size} 话",
        )
        SeriesFollowCardState.UP_TO_DATE -> RavenGroupedRow(
            title = "暂无未读新话",
            subtitle = "下次检查会在新章节发布后提醒。",
            icon = RavenIcons.Outlined.CheckCircle,
            iconTint = colors.inkTertiary,
        )
    }
}

/** Opens the original site detail; the follow card never substitutes its own bookshelf. */
@Composable
private fun SeriesFollowCatalogRow(row: SeriesFollowRow, navigator: LibraryNavigator) {
    RavenGroupedRow(
        title = "查看连载目录",
        subtitle = row.follow.lastCheckedAt?.let { "上次检查 · ${formatRelativeTime(it)}" }
            ?: "进入作品详情与完整章节目录",
        icon = RavenIcons.AutoMirrored.MenuBook,
        showChevron = true,
        onClick = {
            navigator.openGallery(
                siteId = row.follow.siteId,
                mediaId = row.follow.seriesId,
                url = row.follow.url,
            )
        },
    )
}
