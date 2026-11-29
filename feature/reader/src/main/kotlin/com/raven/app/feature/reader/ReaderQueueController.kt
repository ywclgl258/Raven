package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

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
    private val emitEvent: (ReaderEvent) -> Unit,
) {
    private var hasPromptedQueueForCurrentBook = false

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
    }

    fun onPageChanged(currentPage: Int) {
        val snapshot = state.value
        val lastPage = snapshot.pageNumbers.lastOrNull() ?: return
        val onFinalSheet = lastPage in snapshot.currentSheetPages || currentPage >= lastPage
        if (!onFinalSheet) return

        val session = snapshot.queueSession ?: return
        // A partial offline download only exposes the pages that exist on disk. Reaching the last
        // of those must never mark the whole work completed in the library.
        val hasFullBookRange = snapshot.totalPages > 0 &&
            snapshot.pageNumbers.size >= snapshot.totalPages &&
            snapshot.pageNumbers.firstOrNull() == 1 &&
            snapshot.pageNumbers.lastOrNull() == snapshot.totalPages
        if (hasFullBookRange) {
            scope.launch(dispatchers.io) {
                runCatching {
                    shelfRepository.setItemCompleted(
                        shelfId = session.shelfId,
                        siteId = siteId,
                        mediaId = mediaId,
                        completed = true,
                    )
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
        val current = state.value.queueSession ?: return false
        val advanced = playbackQueueStore.advance(current.token, siteId, mediaId) ?: return false
        val nextItem = advanced.currentItem ?: run {
            playbackQueueStore.restore(current, advanced)
            return false
        }
        flushProgress()
        update { it.copy(showQueueNextCard = false, queueSession = advanced) }
        emitEvent(
            ReaderEvent.OpenNextQueueItem(
                previous = current,
                replacement = advanced,
                nextItem = nextItem,
            ),
        )
        return true
    }

    fun rollbackQueueAdvance(previous: PlaybackQueueSession, replacement: PlaybackQueueSession) {
        playbackQueueStore.restore(previous, replacement)
        update { it.copy(queueSession = previous, showQueueNextCard = true) }
    }
}
