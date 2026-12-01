package com.raven.app.core.database

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlin.ConsistentCopyVisibility

/** Shared policy for private library data. No persisted value can unlock it. */
class PrivateLibraryAccess(
    private val settings: SettingsDataStore,
    private val dao: PrivateLibraryDao,
    private val scope: CoroutineScope,
    private val restoreSyncTimeoutMs: Long = DEFAULT_RESTORE_SYNC_TIMEOUT_MS,
) {
    data class Session(
        val unlocked: Boolean = false,
        val revision: Long = 0,
        val restoring: Boolean = false,
        val restoreEpoch: Long = 0,
    )

    private val _session = MutableStateFlow(Session())
    val session = _session.asStateFlow()

    private val observedMetadata = combine(
        settings.settings.map { it.hiddenSiteIds }.distinctUntilChanged(),
        dao.observeHiddenLibrary(),
        ::libraryVisibility,
    )
    private data class Snapshot(val epoch: Long, val policy: PrivateLibraryVisibility)
    private val refreshEpoch = MutableStateFlow(0L)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val metadata = refreshEpoch.flatMapLatest { epoch ->
        if (epoch == 0L) observedMetadata.map { Snapshot(epoch, it) }
        else flow {
            // Immediately use the committed rows, even if Room's invalidation flow is delayed.
            emit(Snapshot(epoch, readPersistedPolicy()))
            var observerCaughtUp = false
            observedMetadata.collect { observed ->
                val policy = if (observerCaughtUp) observed else readPersistedPolicy()
                observerCaughtUp = policy == observed
                emit(Snapshot(epoch, policy))
            }
        }.retryWhen { cause, _ ->
            if (cause is CancellationException || cause !is Exception) return@retryWhen false
            RavenLog.e(TAG, "Waiting to read restored private library visibility", cause)
            delay(1_000L)
            true
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private suspend fun readPersistedPolicy() =
        libraryVisibility(settings.readPersistedSettings().hiddenSiteIds, dao.readHiddenLibrary())

    fun unlock() {
        _session.update { if (it.restoring) it else it.copy(unlocked = true) }
    }

    fun lock() {
        _session.update { if (it.unlocked) it.copy(unlocked = false, revision = it.revision + 1) else it }
    }

    fun observe(includeUnlocked: Boolean = true): Flow<PrivateLibraryVisibility> =
        combine(metadata, session) { _, _ -> snapshot(includeUnlocked) }
            .filterNotNull().distinctUntilChanged()

    fun snapshot(includeUnlocked: Boolean = true): PrivateLibraryVisibility? =
        session.value.let { current ->
            val data = metadata.value
            if (current.restoring || (data != null && data.epoch != current.restoreEpoch)) RESTORING
            else data?.policy?.copy(revealPrivate = includeUnlocked && current.unlocked)
        }

    suspend fun current(includeUnlocked: Boolean = true): PrivateLibraryVisibility =
        snapshot(includeUnlocked) ?: observe(includeUnlocked).first()

    /** Hold library readers closed until both restored data sources have emitted their privacy flags. */
    internal suspend fun <T> duringRestore(action: suspend () -> T): T {
        _session.update {
            it.copy(
                unlocked = false,
                revision = it.revision + if (it.unlocked) 1 else 0,
                restoring = true,
                restoreEpoch = it.restoreEpoch + 1,
            )
        }
        return try {
            action()
        } finally {
            withContext(NonCancellable) {
                val epoch = _session.value.restoreEpoch
                refreshEpoch.value = epoch
                val ready = withTimeoutOrNull(restoreSyncTimeoutMs) { metadata.first { it?.epoch == epoch } }
                if (ready != null) finishRestore(epoch)
                else scope.launch {
                    metadata.first { it != null && it.epoch >= epoch }
                    finishRestore(epoch)
                }
            }
        }
    }

    private fun finishRestore(epoch: Long) {
        _session.update { if (it.restoreEpoch == epoch) it.copy(unlocked = false, restoring = false) else it }
    }

    private companion object {
        const val TAG = "PrivateLibraryAccess"
        const val DEFAULT_RESTORE_SYNC_TIMEOUT_MS = 10_000L
        val RESTORING = PrivateLibraryVisibility(emptySet(), emptySet(), emptyMap(), restoring = true)
    }
}

@ConsistentCopyVisibility
data class PrivateLibraryVisibility internal constructor(
    val hiddenSiteIds: Set<SiteId>,
    private val hiddenShelfIds: Set<String>,
    private val hiddenMediaIds: Map<SiteId, Set<String>>,
    val revealPrivate: Boolean = false,
    val restoring: Boolean = false,
) {
    val hasPrivateData: Boolean get() = restoring || hiddenSiteIds.isNotEmpty() || hiddenShelfIds.isNotEmpty() || hiddenMediaIds.isNotEmpty()

    fun allowsSite(siteId: SiteId): Boolean = !restoring && (revealPrivate || siteId !in hiddenSiteIds)

    fun allowsShelf(shelfId: String): Boolean = !restoring && (revealPrivate || shelfId !in hiddenShelfIds)

    fun allowsMedia(siteId: SiteId, mediaId: String): Boolean =
        allowsSite(siteId) && (revealPrivate || mediaId !in hiddenMediaIds[siteId].orEmpty())
}

private fun libraryVisibility(sites: Set<SiteId>, rows: List<PrivateLibraryIdentity>): PrivateLibraryVisibility {
    val shelfIds = mutableSetOf<String>()
    val mediaBySite = mutableMapOf<SiteId, MutableSet<String>>()
    for (row in rows) {
        if (row.siteId == null) shelfIds += row.targetId
        else mediaBySite.getOrPut(SiteId.of(row.siteId)) { mutableSetOf() } += row.targetId
    }
    return PrivateLibraryVisibility(sites, shelfIds, mediaBySite)
}

internal fun <T, R> Flow<T>.withLibraryVisibility(
    access: PrivateLibraryAccess?,
    includeUnlocked: Boolean = true,
    transform: (T, PrivateLibraryVisibility?) -> R,
): Flow<R> = if (access == null) {
    map { transform(it, null) }
} else {
    combine(this, access.observe(includeUnlocked)) { data, policy ->
        transform(data, access.snapshot(includeUnlocked) ?: policy)
    }
}

fun <T> Flow<List<T>>.filterLibraryMedia(
    access: PrivateLibraryAccess?,
    site: (T) -> SiteId,
    media: (T) -> String,
    includeUnlocked: Boolean = true,
): Flow<List<T>> = withLibraryVisibility(access, includeUnlocked) { rows, policy ->
    if (policy == null) rows else rows.filter { policy.allowsMedia(site(it), media(it)) }
}
