package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns the reader's sequential shelf queue, including completion and navigation rollback. */
internal class ReaderQueueController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteId: SiteId,
    private val mediaId: String,
    private val queueToken: String?,
    private val shelfRepository: ShelfRepository,
    private val playbackQueueStore: PlaybackQueueStore,
    private val state: StateFlow<ReaderUiState>,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    private val flushProgress: () -> Unit,
    private val emitEvent: (ReaderEvent) -> Boolean,
    private val notice: (String) -> Unit,
) {
    private var hasPromptedQueueForCurrentBook = false
    private var completionJob: Job? = null
    private var completedShelfId: String? = null
    private var pendingAdvance: ReaderEvent.OpenNextQueueItem? = null

    fun observe() {
        val token = queueToken
        if (token.isNullOrBlank()) return
        scope.launch(dispatchers.main) {
            playbackQueueStore.currentSession.collectLatest {
                val active = playbackQueueStore.sessionFor(token, siteId, mediaId)
                update { state ->
                    state.copy(
                        queueSession = active,
                        showQueueNextCard = if (active?.hasNext != true) false else state.showQueueNextCard,
                    )
                }
            }
        }
        scope.launch(dispatchers.main) {
            state
                .map { snapshot -> snapshot.albumBlockSize != null && canCompleteOnCurrentState(snapshot, snapshot.currentPage) }
                .distinctUntilChanged()
                .filter { it }
                .collect { onPageChanged(state.value.currentPage) }
        }
    }

    private fun canCompleteOnCurrentState(snapshot: ReaderUiState, currentPage: Int): Boolean {
        val lastPage = snapshot.pageNumbers.lastOrNull() ?: return false
        val onFinalSheet = lastPage in snapshot.currentSheetPages || currentPage >= lastPage
        if (!onFinalSheet || snapshot.queueSession == null) return false
        if (snapshot.albumBlockSize == null) return true
        return snapshot.activeStripChapter == null &&
            lastPage in snapshot.currentSheetPages &&
            snapshot.isCurrentPageRenderReady
    }

    fun onPageChanged(currentPage: Int) {
        val snapshot = state.value
        if (!canCompleteOnCurrentState(snapshot, currentPage)) return
        val session = snapshot.queueSession ?: return
        // A partial offline download only exposes the pages that exist on disk. Reaching the last
        // of those must never mark the whole work completed in the library.
        val hasFullBookRange = snapshot.totalPages > 0 &&
            snapshot.pageNumbers.size >= snapshot.totalPages &&
            snapshot.pageNumbers.firstOrNull() == 1 &&
            snapshot.pageNumbers.lastOrNull() == snapshot.totalPages
        if (hasFullBookRange && completedShelfId != session.shelfId && completionJob?.isActive != true) {
            completionJob = scope.launch(dispatchers.main) {
                readerResult {
                    withContext(dispatchers.io) {
                        shelfRepository.setItemCompleted(
                            shelfId = session.shelfId,
                            siteId = siteId,
                            mediaId = mediaId,
                            completed = true,
                        )
                    }
                }.onSuccess { completedShelfId = session.shelfId }.onFailure {
                    RavenLog.w("ReaderQueue", "Unable to mark item completed (${it.javaClass.simpleName})")
                }
            }
        }
        if (session.hasNext && !hasPromptedQueueForCurrentBook) {
            hasPromptedQueueForCurrentBook = true
            update { it.copy(showQueueNextCard = true) }
        }
    }

    fun dismissQueueNextCard() {
        update { it.copy(showQueueNextCard = false) }
    }

    fun endQueueSession() {
        val token = state.value.queueSession?.token ?: queueToken
        if (!token.isNullOrBlank()) {
            playbackQueueStore.end(token)
        }
        update { it.copy(showQueueNextCard = false, queueSession = null) }
    }

    fun advanceQueue(): Boolean {
        if (pendingAdvance != null) return false
        val current = playbackQueueStore.sessionFor(queueToken, siteId, mediaId) ?: return false
        val nextItem = current.nextItem ?: return false
        if (current.offlineOnly && nextItem.kind.isAudio) {
            notice("音声暂不支持离线播放")
            return false
        }
        val event = ReaderEvent.OpenNextQueueItem(current, current.copy(currentIndex = current.currentIndex + 1), nextItem)
        pendingAdvance = event
        if (emitEvent(event)) return true
        pendingAdvance = null
        return false
    }

    suspend fun open(event: ReaderEvent.OpenNextQueueItem, open: suspend () -> Boolean) {
        if (pendingAdvance !== event) return
        if (playbackQueueStore.snapshot() != event.previous) {
            pendingAdvance = null
            return
        }
        val advanced = playbackQueueStore.advance(event.previous.token, siteId, mediaId) ?: run {
            pendingAdvance = null
            return
        }
        try {
            flushProgress()
            if (open()) {
                update { it.copy(showQueueNextCard = false, queueSession = null) }
                pendingAdvance = null
                return
            }
        } catch (cancelled: CancellationException) {
            rollbackQueueAdvance(event.previous, advanced)
            throw cancelled
        } catch (error: Exception) {
            RavenLog.w("ReaderQueue", "Queue item handoff failed (${error.javaClass.simpleName})")
        }
        rollbackQueueAdvance(event.previous, advanced)
        pendingAdvance = null
        notice("无法打开队列下一项")
    }

    private fun rollbackQueueAdvance(previous: PlaybackQueueSession, replacement: PlaybackQueueSession) {
        if (playbackQueueStore.snapshot() == replacement) playbackQueueStore.restore(previous, replacement)
        val active = playbackQueueStore.sessionFor(previous.token, siteId, mediaId)
        update { it.copy(queueSession = active, showQueueNextCard = active?.hasNext == true) }
    }
}
