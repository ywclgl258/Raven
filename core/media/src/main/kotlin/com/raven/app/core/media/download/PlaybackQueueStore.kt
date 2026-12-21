package com.raven.app.core.media.download

import android.content.Context
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * Active sequential playback/reading queue identified by a compact UUID [token] (never passing
 * large item lists across Android Binder Intent/Navigation extras).
 */
@Serializable
data class PlaybackQueueSession(
    val token: String,
    val shelfId: String,
    val title: String,
    @Serializable(with = PlaybackQueueItemsSerializer::class) val items: List<MediaItem>,
    val currentIndex: Int = 0,
    val offlineOnly: Boolean = false,
) {
    val currentItem: MediaItem? get() = items.getOrNull(currentIndex)
    val nextItem: MediaItem? get() = items.getOrNull(currentIndex + 1)
    val hasNext: Boolean get() = nextItem != null
    val remainingCount: Int get() = (items.size - currentIndex - 1).coerceAtLeast(0)
}

/**
 * Result of starting an offline-only sequential session, reporting skipped non-offline entries.
 */
data class OfflineQueueStartResult(
    val session: PlaybackQueueSession,
    val skippedCount: Int,
)

/**
 * UUID-token sequential playback & reading queue supporting online and offline-only sessions
 * without bloating Binder extras or blocking the main thread with synchronous `.commit()`.
 */
class PlaybackQueueStore(
    private val persistence: PlaybackQueuePersistence = InMemoryPlaybackQueuePersistence(),
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val tokenGenerator: () -> String = { UUID.randomUUID().toString() },
    private val applicationScope: CoroutineScope? = null,
) {
    constructor(
        context: Context,
        dispatchers: AppDispatchers = DefaultAppDispatchers(),
        applicationScope: CoroutineScope? = null,
    ) : this(
        persistence = AtomicFilePlaybackQueuePersistence(
            File(context.applicationContext.filesDir, "playback-queue.json"),
        ),
        dispatchers = dispatchers,
        applicationScope = applicationScope,
    )

    private val lock = Any()
    private val persistDirty = AtomicBoolean(false)
    private val persistRunning = AtomicBoolean(false)
    private val _currentSession = MutableStateFlow(persistence.load())
    val currentSession: StateFlow<PlaybackQueueSession?> = _currentSession.asStateFlow()

    fun snapshot(): PlaybackQueueSession? = synchronized(lock) { _currentSession.value }

    /**
     * Starts a new sequential session for [items] (deduplicated by `compositeKey`, capped at `50_000`).
     */
    fun start(
        title: String,
        shelfId: String,
        items: List<MediaItem>,
        offlineOnly: Boolean = false,
    ): PlaybackQueueSession = startUnique(title, shelfId, items.uniqueQueueItems(), offlineOnly)

    private fun startUnique(
        title: String,
        shelfId: String,
        unique: List<MediaItem>,
        offlineOnly: Boolean,
    ): PlaybackQueueSession {
        require(unique.isNotEmpty() && unique.size <= MAX_QUEUE_ITEMS) {
            "队列条目数必须在 1..$MAX_QUEUE_ITEMS 之间"
        }
        val session = PlaybackQueueSession(
            token = tokenGenerator(),
            shelfId = shelfId,
            title = title,
            items = unique,
            currentIndex = 0,
            offlineOnly = offlineOnly,
        )
        return writeLocked(session)
    }

    /**
     * Starts an offline-only sequential session after checking each candidate with [isOfflineReady],
     * skipping unavailable items and reporting how many were skipped.
     */
    suspend fun startOfflineFiltered(
        title: String,
        shelfId: String,
        candidates: List<MediaItem>,
        isOfflineReady: suspend (MediaItem) -> Boolean,
    ): OfflineQueueStartResult = withContext(dispatchers.io) {
        val unique = candidates.uniqueQueueItems()
        val ready = unique.filter { isOfflineReady(it) }
        check(ready.isNotEmpty()) { "当前筛选下没有完整可离线打开的未完成作品" }
        val session = startUnique(title, shelfId, ready, offlineOnly = true)
        OfflineQueueStartResult(
            session = session,
            skippedCount = unique.size - ready.size,
        )
    }

    /**
     * Validates that [token] matches the active session AND [siteId]/[mediaId] is the current head.
     */
    fun sessionFor(token: String?, siteId: SiteId, mediaId: String): PlaybackQueueSession? {
        if (token.isNullOrBlank()) return null
        val active = snapshot() ?: return null
        if (active.token != token) return null
        val current = active.currentItem ?: return null
        return active.takeIf { current.siteId == siteId && current.id == mediaId }
    }

    /**
     * Advances the queue to the next item if [token] and `(siteId, mediaId)` match the current item.
     * Returns `null` if the queue ended or token/item does not match.
     */
    fun advance(token: String, siteId: SiteId, mediaId: String): PlaybackQueueSession? = synchronized(lock) {
        val active = sessionFor(token, siteId, mediaId) ?: return null
        if (!active.hasNext) return null
        writeLocked(active.copy(currentIndex = active.currentIndex + 1))
    }

    /**
     * Selects any queue entry by [index], provided [token] and `(siteId, mediaId)` still match the
     * active item. Returns the updated session, or `null` for stale/invalid selections. Selecting
     * the current index is a successful no-op and never changes the persisted session.
     */
    fun select(
        token: String,
        siteId: SiteId,
        mediaId: String,
        index: Int,
    ): PlaybackQueueSession? = synchronized(lock) {
        val active = sessionFor(token, siteId, mediaId) ?: return null
        if (index !in active.items.indices) return null
        if (index == active.currentIndex) return active
        writeLocked(active.copy(currentIndex = index))
    }

    /**
     * Removes [index] while keeping [token] stable and shifting `currentIndex` so the active item is
     * preserved; removing the sole entry ends the session. Callers must open a shifted current item.
     */
    fun removeAt(token: String, index: Int): PlaybackQueueSession? = synchronized(lock) {
        val active = _currentSession.value?.takeIf { it.token == token } ?: return null
        if (active.items.size == 1 && index in active.items.indices) {
            end(token)
            return null
        }
        val removal = active.removedAt(index) ?: return null
        writeLocked(active.copy(items = removal.items, currentIndex = removal.currentIndex))
    }

    /**
     * Reorders [from] to [to] while preserving the active item: moving the current entry follows it,
     * and crossing the current entry shifts its index accordingly. Returns `null` for stale tokens.
     */
    fun move(token: String, from: Int, to: Int): PlaybackQueueSession? = synchronized(lock) {
        val active = _currentSession.value?.takeIf { it.token == token } ?: return null
        val reordered = active.reordered(from, to) ?: return null
        if (reordered === active) return active
        writeLocked(reordered)
    }

    fun end(token: String) {
        synchronized(lock) {
            if (_currentSession.value?.token != token) return
            persistLatestLocked(null)
        }
    }

    fun endIfCurrent(token: String, siteId: SiteId, mediaId: String) = synchronized(lock) {
        if (sessionFor(token, siteId, mediaId) != null) {
            end(token)
        }
    }

    /**
     * Rolls back an [advance] or [start] if the UI fails to open the next item.
     */
    fun restore(previous: PlaybackQueueSession?, replacement: PlaybackQueueSession) {
        synchronized(lock) {
            val active = _currentSession.value
            if (active?.token != replacement.token || active.currentIndex != replacement.currentIndex) return
            if (previous == null) {
                end(replacement.token)
            } else {
                writeLocked(previous)
            }
        }
    }

    private fun writeLocked(session: PlaybackQueueSession): PlaybackQueueSession = synchronized(lock) {
        persistLatestLocked(session)
        session
    }

    private fun persistLatestLocked(session: PlaybackQueueSession?) {
        val scope = applicationScope
        if (scope == null) persistence.save(session)
        _currentSession.value = session
        if (scope != null) {
            persistDirty.set(true)
            scheduleAsyncPersist(scope)
        }
    }

    private fun scheduleAsyncPersist(scope: CoroutineScope) {
        if (!persistRunning.compareAndSet(false, true)) return
        scope.launch(dispatchers.io) {
            try {
                while (persistDirty.getAndSet(false)) {
                    val snapshotToSave = synchronized(lock) { _currentSession.value }
                    withDownloadFallback("PlaybackQueueStore", "Unable to save playback queue", Unit) {
                        persistence.save(snapshotToSave)
                    }
                }
            } finally {
                persistRunning.set(false)
                if (persistDirty.get()) {
                    scheduleAsyncPersist(scope)
                }
            }
        }
    }

    companion object {
        const val MAX_QUEUE_ITEMS: Int = 50_000
    }
}
