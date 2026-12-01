package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.media.download.PlaybackQueueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class ShelfDetailOfflineActions(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val shelfId: String,
    private val downloadGateway: LibraryDownloadGateway,
    private val playbackQueueStore: PlaybackQueueStore,
    private val uiState: StateFlow<ShelfDetailUiState>,
    private val ephemeralState: MutableStateFlow<ShelfEphemeralState>,
) {
    fun startSequentialOnline(includeCompleted: Boolean) {
        val snapshot = uiState.value
        val candidates = selectQueueCandidates(snapshot.visibleEntries, includeCompleted)
        if (candidates.isEmpty()) {
            ephemeralState.update { it.copy(message = "当前筛选下没有可连续观看或阅读的作品") }
            return
        }
        scope.launch(dispatchers.io) {
            runCatching {
                playbackQueueStore.start(
                    title = snapshot.title.ifBlank { "顺序队列" },
                    shelfId = shelfId,
                    items = candidates.map { it.mediaItem },
                    offlineOnly = false,
                )
            }.onSuccess { session ->
                val first = session.currentItem ?: return@onSuccess
                ephemeralState.update {
                    it.copy(pendingLaunch = ShelfQueueLaunchEvent(first, session.token, offlineOnly = false))
                }
            }.onFailure { error ->
                ephemeralState.update { it.copy(message = error.message ?: "无法启动顺序播放") }
            }
        }
    }

    fun startSequentialOffline(includeCompleted: Boolean) {
        val snapshot = uiState.value
        val candidates = selectQueueCandidates(snapshot.visibleEntries, includeCompleted)
        if (candidates.isEmpty()) {
            ephemeralState.update { it.copy(message = "当前筛选下没有可离线打开的作品") }
            return
        }
        scope.launch(dispatchers.io) {
            try {
                val result = playbackQueueStore.startOfflineFiltered(
                    title = snapshot.title.ifBlank { "离线队列" },
                    shelfId = shelfId,
                    candidates = candidates.map { it.mediaItem },
                    isOfflineReady = { item ->
                        downloadGateway.isOfflineReady(item.siteId, item.id, item.kind)
                    },
                )
                val first = result.session.currentItem ?: return@launch
                val skipNote = if (result.skippedCount > 0) "已跳过 ${result.skippedCount} 项未离线作品" else null
                ephemeralState.update {
                    it.copy(
                        pendingLaunch = ShelfQueueLaunchEvent(
                            firstItem = first,
                            queueToken = result.session.token,
                            offlineOnly = true,
                            skippedCount = result.skippedCount,
                        ),
                        message = skipNote,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                ephemeralState.update {
                    it.copy(message = error.message ?: "当前筛选下没有完整可离线打开的作品")
                }
            }
        }
    }

    fun enqueueMissingDownloads() {
        val snapshot = uiState.value
        val missing = snapshot.offlinePrep.missingItems
        if (missing.isEmpty()) {
            ephemeralState.update { it.copy(message = "当前筛选下的作品已全部离线或已在队列中") }
            return
        }
        runCatching {
            downloadGateway.enqueueBatch(items = missing.map { it.mediaItem }, groupName = snapshot.title.trim())
        }.onSuccess {
            ephemeralState.update { it.copy(message = "正在将 ${missing.size} 项作品加入离线下载…") }
        }.onFailure { error ->
            ephemeralState.update { it.copy(message = error.message ?: "加入批量下载失败") }
        }
    }

    private fun selectQueueCandidates(visible: List<ShelfEntryUi>, includeCompleted: Boolean): List<ShelfEntryUi> {
        if (includeCompleted) return visible
        return visible.filterNot { it.completed }.ifEmpty { visible }
    }
}
