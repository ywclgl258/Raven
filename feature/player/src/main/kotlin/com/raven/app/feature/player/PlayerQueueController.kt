package com.raven.app.feature.player

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.media.playback.PlayerEngineState
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class PlayerQueueNavigation(
    val id: Long,
    val effect: PlayerSideEffect.QueueNavigation,
    val selection: PlayerQueueSelection,
)

internal data class PlayerQueueSelection(
    val item: MediaItem,
    val target: PlayerLaunchArgs,
    val previous: PlaybackQueueSession,
    val index: Int,
    val removeCurrent: Boolean,
)

/**
 * Pure queue-order policy shared by [PlayerQueueController] (advance) and the UI projection
 * (`buildPlayerQueueUiState`), so the ended overlay and auto-continue countdown always agree
 * with what "next" really means under the active repeat/shuffle settings.
 */
private fun canAdvanceQueue(
    currentIndex: Int,
    itemCount: Int,
    repeatMode: QueueRepeatMode,
    shuffle: Boolean,
): Boolean = checkNotNull(RustParsers.request(731, {
    text("QUEUE_CAN_ADVANCE")
    int(currentIndex)
    int(itemCount)
    text(repeatMode.name)
    flag(shuffle)
}) { flag() }) { "Rust player queue advance rule (op 731) unavailable" }

/** Resolves the next queue index, honoring repeat-all wrap-around and shuffle selection. */
private fun resolveQueueAdvanceIndex(
    currentIndex: Int,
    itemCount: Int,
    repeatMode: QueueRepeatMode,
    shuffle: Boolean,
    randomIndex: (Int) -> Int,
): Int? {
    val randomOffset = if (shuffle && itemCount > 1 && repeatMode != QueueRepeatMode.ONE) randomIndex(itemCount - 1) else 0
    return checkNotNull(RustParsers.request(731, {
        text("QUEUE_ADVANCE_INDEX")
        int(currentIndex)
        int(itemCount)
        text(repeatMode.name)
        flag(shuffle)
        int(randomOffset)
    }) {
        val next = int()
        require(next in -1 until itemCount)
        next
    }) { "Rust player queue index rule (op 731) unavailable" }.takeIf { it >= 0 }
}

/**
 * Projects the active [PlaybackQueueSession] into [PlayerQueueUiState], applying the session-level
 * repeat/shuffle policy so the ended overlay and auto-continue countdown agree with what
 * `PlayerQueueController.advance()` will actually do next.
 */
internal fun buildPlayerQueueUiState(
    target: PlayerLaunchArgs?,
    queueSession: PlaybackQueueSession?,
    local: PlayerLocalState,
    appSettings: AppSettings,
): PlayerQueueUiState? {
    if (target == null || target.queueToken.isNullOrBlank()) return null
    val session = queueSession?.takeIf { candidate ->
        candidate.token == target.queueToken &&
            candidate.currentItem?.siteId == target.siteId &&
            candidate.currentItem?.id == target.mediaId
    } ?: return null
    val repeatMode = local.queueRepeatMode
    val shuffle = local.queueShuffle
    val nextItem = when {
        repeatMode == QueueRepeatMode.ONE -> null
        session.nextItem != null -> session.nextItem
        repeatMode == QueueRepeatMode.ALL && session.items.size > 1 -> session.items.first()
        else -> null
    }
    return PlayerQueueUiState(
        token = session.token,
        title = session.title,
        currentIndex = session.currentIndex,
        items = session.items,
        totalCount = session.items.size,
        nextItem = nextItem,
        remainingCount = session.remainingCount,
        offlineOnly = session.offlineOnly,
        repeatMode = repeatMode,
        shuffle = shuffle,
        autoContinueEnabled = appSettings.autoContinueQueue,
        autoContinueCountdownActive = local.autoContinueDeadlineElapsedMs != null,
        autoContinueRemainingMs = local.autoContinueRemainingMs,
    )
}

/** Keeps a requested selection pending until its destination is ready. */
internal class PlayerQueueController(
    private val store: PlaybackQueueStore,
    private val scope: CoroutineScope,
    private val activeTarget: () -> PlayerLaunchArgs?,
    private val localState: MutableStateFlow<PlayerLocalState>,
    private val settings: () -> AppSettings,
    private val engine: () -> PlayerEngineState,
    private val elapsedRealtime: () -> Long,
    private val openArgs: (PlayerLaunchArgs, PlayerQueueSelection) -> Unit,
    private val persistProgress: suspend (PlayerLaunchArgs, Boolean) -> Unit,
    private val notice: (String) -> Unit,
    private val canOpenItem: (MediaItem) -> Boolean = { true },
    private val randomIndex: (Int) -> Int = { kotlin.random.Random.nextInt(it) },
) {
    private var inPlace: PlayerQueueSelection? = null
    private val pending = MutableStateFlow<PlayerQueueNavigation?>(null)
    val pendingNavigation = pending.asStateFlow()
    private var nextNavigationId = 0L

    fun select(index: Int): Boolean {
        val target = activeTarget() ?: return false
        val token = target.queueToken ?: return false
        if (inPlace != null || pending.value != null) return false
        val previous = store.sessionFor(token, target.siteId, target.mediaId) ?: return false
        val item = previous.items.getOrNull(index) ?: return false
        if (index == previous.currentIndex) return false

        clearCountdown()
        return requestSelection(PlayerQueueSelection(item, target, previous, index, removeCurrent = false))
    }

    /**
     * Removes an entry with stable token semantics. Removing the current entry opens its successor
     * (or predecessor when it was last) through the same in-place flow; removing the sole entry ends
     * the queue while leaving the current media playable.
     */
    fun remove(index: Int): Boolean {
        val target = activeTarget() ?: return false
        val token = target.queueToken ?: return false
        if (inPlace != null || pending.value != null) return false
        val previous = store.sessionFor(token, target.siteId, target.mediaId) ?: return false
        if (index !in previous.items.indices) return false
        val removesCurrent = index == previous.currentIndex
        if (removesCurrent) {
            clearCountdown()
            val replacement = previous.items.getOrNull(index + 1) ?: previous.items.getOrNull(index - 1)
            if (replacement != null) {
                return requestSelection(PlayerQueueSelection(replacement, target, previous, index, removeCurrent = true))
            }
        }
        val updated = store.removeAt(token, index)
        if (updated == null) {
            return previous.items.size == 1 && store.snapshot() == null
        }
        if (!updated.hasNext) clearCountdown()
        return true
    }

    fun advance(): Boolean {
        val target = activeTarget() ?: return false
        val token = target.queueToken ?: return false
        val current = store.sessionFor(token, target.siteId, target.mediaId) ?: return false
        val local = localState.value
        val next = resolveQueueAdvanceIndex(
            currentIndex = current.currentIndex,
            itemCount = current.items.size,
            repeatMode = local.queueRepeatMode,
            shuffle = local.queueShuffle,
            randomIndex = randomIndex,
        ) ?: return false
        return select(next)
    }

    private fun canOpen(item: MediaItem, offlineOnly: Boolean): Boolean {
        if (!canOpenItem(item)) {
            notice("请先解锁私密空间")
            return false
        }
        if (item.kind.isAudio && offlineOnly) {
            notice("音声暂不支持离线播放")
            return false
        }
        return true
    }

    private fun requestSelection(selection: PlayerQueueSelection): Boolean {
        val item = selection.item
        val previous = selection.previous
        if (!canOpen(item, previous.offlineOnly)) return false
        if (item.kind.isVideo) {
            inPlace = selection
            val args = PlayerLaunchArgs.fromMediaItem(
                item, autoplay = true, offlineOnly = previous.offlineOnly, queueToken = previous.token,
            )
            openArgs(args, selection)
        } else {
            val effect = if (item.kind.isAudio) PlayerSideEffect.OpenAudioFromQueue(item, previous.token)
            else PlayerSideEffect.OpenGalleryFromQueue(item, previous.offlineOnly, previous.token)
            pending.value = PlayerQueueNavigation(++nextNavigationId, effect, selection)
        }
        return true
    }

    fun commitInPlace(selection: PlayerQueueSelection): Boolean =
        inPlace === selection && applySelection(selection) != null

    fun clearInPlace(selection: PlayerQueueSelection? = inPlace) {
        if (inPlace === selection) inPlace = null
    }

    private fun applySelection(selection: PlayerQueueSelection): PlaybackQueueSession? {
        val previous = selection.previous
        val target = selection.target
        if (activeTarget()?.compositeKey != target.compositeKey || store.snapshot() != previous ||
            !canOpen(selection.item, previous.offlineOnly)
        ) return null
        return if (selection.removeCurrent) store.removeAt(previous.token, selection.index)
        else store.select(previous.token, target.siteId, target.mediaId, selection.index)
    }

    fun deliverNavigation(id: Long, open: (PlayerSideEffect.QueueNavigation) -> Unit) {
        val request = pending.value?.takeIf { it.id == id } ?: return
        val selection = request.selection
        val selected = applySelection(selection)
        try {
            if (selected == null) return
            scope.launch {
                runCatching { persistProgress(selection.target, true) }.onFailure {
                    if (it is CancellationException) throw it
                    RavenLog.w("PlayerQueue", "Unable to save progress (${it.javaClass.simpleName})")
                }
            }
            open(request.effect)
        } catch (error: Exception) {
            if (selected != null && store.snapshot() == selected) store.restore(selection.previous, selected)
            if (error is CancellationException) throw error
            notice("无法打开队列下一项")
        } finally {
            if (pending.value?.id == id) pending.value = null
        }
    }

    fun cancelPendingNavigation() { pending.value = null }

    fun cancelCountdown() {
        if (clearCountdown()) notice("已取消自动连播")
    }

    fun clearCountdown(): Boolean {
        val local = localState.value
        if (local.autoContinueDeadlineElapsedMs == null && local.autoContinueRemainingMs == 0L) return false
        localState.update {
            it.copy(autoContinueDeadlineElapsedMs = null, autoContinueRemainingMs = 0L)
        }
        return true
    }

    fun maybeStartCountdown() {
        if (inPlace != null || pending.value != null) return
        if (localState.value.queueRepeatMode == QueueRepeatMode.ONE) return
        if (!settings().autoContinueQueue || localState.value.autoContinueDeadlineElapsedMs != null) return
        val target = activeTarget() ?: return
        val engine = engine()
        if (!engine.isEnded || engine.siteId != target.siteId || engine.mediaId != target.mediaId) return
        val session = store.sessionFor(target.queueToken, target.siteId, target.mediaId) ?: return
        val local = localState.value
        if (!canAdvanceQueue(session.currentIndex, session.items.size, local.queueRepeatMode, local.queueShuffle)) return
        localState.update {
            it.copy(
                autoContinueDeadlineElapsedMs = elapsedRealtime() + PlayerViewModel.AUTO_CONTINUE_COUNTDOWN_MS,
                autoContinueRemainingMs = PlayerViewModel.AUTO_CONTINUE_COUNTDOWN_MS,
            )
        }
    }

    /** Evaluated only by [runForegroundTicker]; no background countdown coroutine is created. */
    fun evaluateTick(nowElapsedMs: Long = elapsedRealtime()): Boolean {
        val deadline = localState.value.autoContinueDeadlineElapsedMs ?: return false
        val target = activeTarget()
        val engine = engine()
        val session = target?.let {
            store.sessionFor(it.queueToken, it.siteId, it.mediaId)
        }
        val local = localState.value
        if (!settings().autoContinueQueue || target == null || !engine.isEnded ||
            engine.siteId != target.siteId || engine.mediaId != target.mediaId ||
            session == null ||
            !canAdvanceQueue(session.currentIndex, session.items.size, local.queueRepeatMode, local.queueShuffle)
        ) {
            clearCountdown()
            return false
        }

        val remaining = deadline - nowElapsedMs
        if (remaining > 0L) {
            if (localState.value.autoContinueRemainingMs != remaining) {
                localState.update { it.copy(autoContinueRemainingMs = remaining) }
            }
            return false
        }

        // Clear before switching so repeated ticks cannot advance the queue twice.
        clearCountdown()
        return advance()
    }
    fun end() {
        cancelPendingNavigation()
        clearInPlace()
        clearCountdown()
        val target = activeTarget() ?: return
        val token = target.queueToken ?: return
        store.endIfCurrent(token, target.siteId, target.mediaId)
    }

    /** Re-evaluates the auto-continue countdown after repeat/shuffle settings change. */
    fun onQueueOptionsChanged() {
        clearCountdown()
        if (localState.value.queueRepeatMode != QueueRepeatMode.ONE) maybeStartCountdown()
    }
}
