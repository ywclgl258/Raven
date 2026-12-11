package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class ShelfDetailOfflineActions(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val shelfId: String,
    private val downloadGateway: LibraryDownloadGateway,
    private val playbackQueueStore: PlaybackQueueStore,
    private val uiState: StateFlow<ShelfDetailUiState>,
    private val ephemeralState: MutableStateFlow<ShelfEphemeralState>,
) {
    private var queueJob: Job? = null
    private val launchMutex = Mutex()

    fun startSequentialOnline(includeCompleted: Boolean) = startQueue(includeCompleted, offlineOnly = false)

    fun startSequentialOffline(includeCompleted: Boolean) = startQueue(includeCompleted, offlineOnly = true)

    private fun startQueue(includeCompleted: Boolean, offlineOnly: Boolean) {
        if (queueJob?.isActive == true) return
        val current = ephemeralState.value
        val pending = current.pendingLaunch
        if (pending != null) {
            if (!current.launchFailed) return
            if (pending.offlineOnly == offlineOnly && playbackQueueStore.sessionFor(
                    pending.queueToken, pending.firstItem.siteId, pending.firstItem.id,
                ) != null
            ) {
                ephemeralState.update { it.copy(pendingLaunch = pending.copy(attempt = pending.attempt + 1), launchFailed = false) }
                return
            }
        }
        val snapshot = uiState.value
        val candidates = selectQueueCandidates(snapshot.visibleEntries, includeCompleted).map { it.mediaItem }
        val errorMessage = if (offlineOnly) "当前筛选下没有完整可离线打开的作品" else "无法启动顺序播放"
        if (candidates.isEmpty()) {
            ephemeralState.update { it.copy(message = errorMessage) }
            return
        }
        ephemeralState.update { it.copy(pendingLaunch = null, launchFailed = false) }
        queueJob = scope.launch {
            try {
                val (session, skippedCount) = withContext(dispatchers.io) {
                    if (offlineOnly) {
                        val result = playbackQueueStore.startOfflineFiltered(
                            title = snapshot.title.ifBlank { "离线队列" },
                            shelfId = shelfId,
                            candidates = candidates,
                            isOfflineReady = { item -> downloadGateway.isOfflineReady(item.siteId, item.id, item.kind) },
                        )
                        result.session to result.skippedCount
                    } else {
                        playbackQueueStore.start(snapshot.title.ifBlank { "顺序队列" }, shelfId, candidates) to 0
                    }
                }
                ensureActive()
                val first = session.currentItem ?: return@launch
                ephemeralState.update {
                    it.copy(
                        pendingLaunch = ShelfQueueLaunchEvent(first, session.token, offlineOnly, skippedCount),
                        message = if (skippedCount > 0) "已跳过 $skippedCount 项未离线作品" else it.message,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ephemeralState.update { it.copy(message = error.message ?: errorMessage) }
            }
        }
    }

    fun consumeLaunchEvent(queueToken: String) {
        ephemeralState.update { state ->
            if (state.pendingLaunch?.queueToken == queueToken) state.copy(pendingLaunch = null, launchFailed = false) else state
        }
    }

    suspend fun deliverLaunch(event: ShelfQueueLaunchEvent, navigator: LibraryNavigator) = launchMutex.withLock {
        if (ephemeralState.value.pendingLaunch != event) return@withLock
        val delivered = try {
            val item = event.firstItem
            playbackQueueStore.sessionFor(event.queueToken, item.siteId, item.id) != null &&
                navigator.deliverQueueLaunch(item, event.offlineOnly, event.queueToken)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            RavenLog.w("ShelfDetailOfflineActions", "queue launch delivery failed (${error.javaClass.simpleName})")
            false
        }
        if (delivered) {
            consumeLaunchEvent(event.queueToken)
        } else {
            ephemeralState.update { state ->
                if (state.pendingLaunch == event) state.copy(launchFailed = true, message = "无法打开队列，请重试") else state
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
