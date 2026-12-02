package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.DownloadItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class DownloadsTransferActions(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val downloadGateway: LibraryDownloadGateway,
    private val controls: MutableStateFlow<DownloadsControls>,
) {
    fun syncFromDisk() {
        var claimed = false
        controls.update { current ->
            if (current.isSyncingDisk) current else {
                claimed = true
                current.copy(isSyncingDisk = true)
            }
        }
        if (!claimed) return
        scope.launch(dispatchers.io) {
            try {
                val recovered = downloadGateway.syncFromDisk()
                controls.update {
                    it.copy(isSyncingDisk = false, message = "磁盘同步完成（校验 ${recovered.size} 条离线记录）")
                }
            } catch (ce: CancellationException) {
                controls.update { it.copy(isSyncingDisk = false) }
                throw ce
            } catch (e: Throwable) {
                controls.update { it.copy(isSyncingDisk = false, message = e.message ?: "同步磁盘记录失败") }
            }
        }
    }

    fun pause(id: String) = runAction("暂停失败") {
        downloadGateway.pause(id)
    }

    fun resume(id: String) = runAction("继续失败") {
        downloadGateway.resume(id)
    }

    fun retry(id: String) = runAction("重试失败") {
        if (!downloadGateway.retryFailed(id)) showMessage("任务暂时无法重试")
    }

    fun movePriority(id: String, delta: Int) = runAction("调整优先级失败") {
        downloadGateway.movePriority(id, delta)
        showQueueOrder("已调整队列优先级，并切换至队列排序")
    }

    fun prioritize(id: String) = runAction("置顶失败") {
        downloadGateway.prioritize(id)
        showQueueOrder("已将任务置顶优先下载，并切换至队列排序")
    }

    private fun showQueueOrder(message: String) {
        controls.update { it.copy(sort = DownloadSort.QUEUE) }
        showMessage(message)
    }

    fun cancelQueued(item: DownloadItem) {
        if (!item.status.isInProgressBucket()) return
        runAction("取消排队失败") {
            downloadGateway.cancelQueued(item.id)
            showMessage("已取消排队「${item.title}」（保留已有缓存，可随时重试）")
        }
    }

    fun togglePinnedKeep(item: DownloadItem) {
        val nextPinned = !item.pinnedKeep
        runAction("更新保留状态失败") {
            downloadGateway.setPinnedKeep(item.id, nextPinned)
            showMessage(if (nextPinned) {
                "已标记保留「${item.title}」，清理已完成时将自动跳过"
            } else {
                "已取消保留「${item.title}」"
            })
        }
    }

    fun delete(item: DownloadItem) = runAction("删除失败") {
        downloadGateway.delete(item.id, item.localPath.orEmpty())
        showMessage("已删除「${item.title}」")
    }

    private fun runAction(errorFallback: String, action: suspend () -> Unit) {
        scope.launch(dispatchers.io) {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage(error.message ?: errorFallback)
            }
        }
    }

    private fun showMessage(message: String) {
        controls.update { it.copy(message = message) }
    }
}
