package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class DownloadsBatchActions(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val downloadGateway: LibraryDownloadGateway,
    private val siteRegistry: SiteRegistry,
    private val controls: MutableStateFlow<DownloadsControls>,
    private val uiState: StateFlow<DownloadsUiState>,
    private val feedback: LibraryActionFeedback,
) {
    /** Batch actions target only downloads in the active site scope. */
    private fun scopedItems(): List<DownloadItem> {
        val site = uiState.value.siteFilter
        return if (site == null) uiState.value.allItems else uiState.value.allItems.filter { it.siteId == site }
    }

    private fun scopePrefix(): String = uiState.value.siteFilter?.let(siteRegistry::displayNameFor)
        ?.let { "「$it」 " }.orEmpty()

    private fun selectedItems(): List<DownloadItem> {
        val ids = uiState.value.selectedIds
        return if (ids.isEmpty()) emptyList() else uiState.value.items.filter { it.id in ids }
    }

    fun pauseAll() = changeTransfers(
        targets = scopedItems().filter { it.status.isActiveTransfer() },
        emptyMessage = "当前没有进行中的下载",
        actionLabel = "暂停",
        action = { downloadGateway.pause(it) },
    )

    fun resumeAll() = changeTransfers(
        targets = scopedItems().filter { it.status == DownloadStatus.PAUSED },
        emptyMessage = "当前没有已暂停的下载",
        actionLabel = "继续",
        action = { downloadGateway.resume(it) },
    )

    fun batchPauseSelected() = changeTransfers(
        targets = selectedItems().filter { it.status.isActiveTransfer() },
        emptyMessage = "所选项中没有进行中的下载",
        actionLabel = "暂停",
        action = { downloadGateway.pause(it) },
    )

    fun batchResumeSelected() = changeTransfers(
        targets = selectedItems().filter { it.status == DownloadStatus.PAUSED },
        emptyMessage = "所选项中没有已暂停的下载",
        actionLabel = "继续",
        action = { downloadGateway.resume(it) },
    )

    fun batchRetrySelected() {
        val targets = selectedItems().filter { it.status.needsAttention() }
        val emptyMessage = "所选项中没有可重试的需处理任务"
        if (targets.isEmpty()) {
            feedback.show(emptyMessage)
            return
        }
        scope.launch(dispatchers.io) {
            val retried = targets.count { attempt { downloadGateway.retryFailed(it.id) } }
            val skipped = targets.size - retried
            feedback.show(
                when {
                    retried > 0 && skipped > 0 -> "已重试 $retried 个选中任务，$skipped 项暂时无法重试"
                    retried > 0 -> "已重试 $retried 个选中任务"
                    else -> emptyMessage
                },
            )
        }
    }

    private fun changeTransfers(
        targets: List<DownloadItem>,
        emptyMessage: String,
        actionLabel: String,
        action: suspend (String) -> Unit,
    ) {
        if (targets.isEmpty()) {
            feedback.show(emptyMessage)
            return
        }
        scope.launch(dispatchers.io) {
            val changed = targets.count { item ->
                attempt {
                    action(item.id)
                    true
                }
            }
            val failed = targets.size - changed
            val site = scopePrefix()
            feedback.show(buildString {
                append("已$actionLabel ${site}$changed 项下载")
                if (failed > 0) append("，$failed 项失败")
            })
        }
    }

    fun retryAllFailed() {
        val targets = scopedItems().filter { it.status.needsAttention() }
        val emptyMessage = "当前没有可重试的需处理任务"
        if (targets.isEmpty()) {
            feedback.show(emptyMessage)
            return
        }
        scope.launch(dispatchers.io) {
            val retried = targets.count { attempt { downloadGateway.retryFailed(it.id) } }
            val skipped = targets.size - retried
            val site = scopePrefix()
            feedback.show(when {
                retried > 0 && skipped > 0 -> "已重新加入 ${site}$retried 个需处理任务，$skipped 项暂时无法重试"
                retried > 0 -> "已重新加入 ${site}$retried 个需处理任务"
                else -> emptyMessage
            })
        }
    }

    fun batchSetPinnedKeep(pinned: Boolean) {
        val ids = uiState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        scope.launch(dispatchers.io) {
            val updated = ids.count {
                attempt {
                    downloadGateway.setPinnedKeep(it, pinned)
                    true
                }
            }
            val failed = ids.size - updated
            controls.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
            feedback.show(buildString {
                append(if (pinned) "已标记保留 $updated 项下载" else "已取消保留 $updated 项下载")
                if (failed > 0) append("，$failed 项失败")
            })
        }
    }

    fun batchDeleteSelected(includePinned: Boolean) {
        val selected = uiState.value.items.filter { it.id in uiState.value.selectedIds }
        if (selected.isEmpty()) return
        val targets = if (includePinned) selected else selected.filterNot { it.pinnedKeep }
        val skippedPinned = selected.size - targets.size
        if (targets.isEmpty()) {
            feedback.show("已跳过 $skippedPinned 项标记保留的下载，当前没有可删除的选中项")
            return
        }
        scope.launch(dispatchers.io) {
            val result = clean(targets, includePinned, completedOnly = false)
            controls.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
            feedback.show(buildString {
                append("已删除 ${result.deleted} 项下载")
                if (skippedPinned > 0) append("（已跳过 $skippedPinned 项标记保留的下载）")
                append(result.details())
            })
        }
    }

    fun deleteCompletedDownloads(includePinned: Boolean) {
        val completed = scopedItems().filter { it.status == DownloadStatus.COMPLETED }
        if (completed.isEmpty()) {
            feedback.show("当前没有可清理的已完成下载")
            return
        }
        val targets = if (includePinned) completed else completed.filterNot { it.pinnedKeep }
        val skippedPinned = completed.size - targets.size
        if (targets.isEmpty()) {
            feedback.show("已跳过 $skippedPinned 项标记保留的下载，当前没有可清理的已完成下载")
            return
        }
        val previous = controls.getAndUpdate { it.copy(isCleaningCompleted = true) }
        if (previous.isCleaningCompleted) return
        scope.launch(dispatchers.io) {
            try {
                val result = clean(targets, includePinned, completedOnly = true)
                feedback.show(completedCleanupMessage(result, skippedPinned, scopePrefix()))
            } finally {
                controls.update { it.copy(isCleaningCompleted = false) }
            }
        }
    }

    private suspend fun clean(
        targets: List<DownloadItem>,
        includePinned: Boolean,
        completedOnly: Boolean,
    ): CleanupResult {
        var deleted = 0
        var releasedBytes = 0L
        var skipped = 0
        var failed = 0
        for (item in targets) {
            try {
                if (downloadGateway.deleteForCleanup(item.id, includePinned, completedOnly)) {
                    deleted++
                    releasedBytes += downloadBytes(item)
                } else {
                    skipped++
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed++
            }
        }
        return CleanupResult(deleted, releasedBytes, skipped, failed)
    }

    private inline fun attempt(action: () -> Boolean): Boolean = try {
        action()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        RavenLog.w("DownloadsBatchActions", "cleanup attempt failed (${error.javaClass.simpleName})")
        false
    }
}

private data class CleanupResult(val deleted: Int, val releasedBytes: Long, val skipped: Int, val failed: Int) {
    fun details(): String = buildString {
        if (skipped > 0) append("，已跳过 $skipped 项正在使用或状态已变化的下载")
        if (failed > 0) append("，$failed 项删除失败")
    }
}

private fun completedCleanupMessage(
    result: CleanupResult,
    skippedPinnedCount: Int,
    scope: String,
): String {
    val skippedSuffix = if (skippedPinnedCount > 0) "（已跳过 $skippedPinnedCount 项标记保留的下载）" else ""
    return "已清理 ${scope}${result.deleted} 个已完成下载，释放 " +
        RavenFormatters.formatByteSize(result.releasedBytes) + skippedSuffix + result.details()
}
