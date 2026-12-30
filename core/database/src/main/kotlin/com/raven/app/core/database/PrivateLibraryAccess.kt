package com.raven.app.core.database

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.dao.BackupRestoreJournalDao
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlin.ConsistentCopyVisibility

/** Shared policy for private library data. No persisted value can unlock it. */
class PrivateLibraryAccess(
    private val settings: SettingsDataStore,
    private val dao: PrivateLibraryDao? = null,
    private val scope: CoroutineScope,
    private val restoreSyncTimeoutMs: Long = DEFAULT_RESTORE_SYNC_TIMEOUT_MS,
    private val restoreJournal: BackupRestoreJournalDao? = null,
    private val transactionRunner: DatabaseTransactionRunner? = null,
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
        transactionRunner.read(Select.HiddenLibrary, native = { observeHidden(it) }) { checkNotNull(dao).observeHiddenLibrary() },
        ::libraryVisibility,
    )
    private data class Snapshot(val epoch: Long, val policy: PrivateLibraryVisibility)
    private val refreshEpoch = MutableStateFlow(0L)

    // Native SQLite always persists a restore journal, even when Room DAOs are absent.
    private val hasRestoreJournal = transactionRunner is RustConnectionTransactionRunner || restoreJournal != null
    private val pendingRestoreId = transactionRunner.read(Select.PendingRestore, native = { pendingRestore(it) }) {
        restoreJournal?.observeRestoreId() ?: flowOf(null)
    }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val metadata = refreshEpoch.flatMapLatest { epoch ->
        pendingRestoreId.flatMapLatest { pendingId ->
            when {
                pendingId != null -> flowOf(Snapshot(epoch, RESTORING))
                epoch == 0L && !hasRestoreJournal -> observedMetadata.map { Snapshot(epoch, it) }
                else -> observeCommittedPolicy(epoch)
            }
        }.retryWhen { cause, _ ->
            if (cause is CancellationException || cause !is Exception) return@retryWhen false
            emit(Snapshot(epoch, RESTORING))
            RavenLog.e(TAG, "Waiting to read private library visibility", cause)
            delay(1_000L)
            true
        }
    }.onEach { publishRestoreStatus(it) }.stateIn(scope, SharingStarted.Eagerly, null)

    private fun observeCommittedPolicy(epoch: Long): Flow<Snapshot> = flow {
        // Read committed settings and rows before relying on observers that may still be catching up.
        emit(Snapshot(epoch, readPersistedPolicy()))
        var observerCaughtUp = false
        observedMetadata.collect { observed ->
            val policy = if (observerCaughtUp) observed else readPersistedPolicy()
            observerCaughtUp = policy == observed
            emit(Snapshot(epoch, policy))
        }
    }

    private suspend fun hasPendingRestore(): Boolean =
        transactionRunner.read(Select.PendingRestore, native = { restoreId(it) }) {
            restoreJournal?.get()?.restoreId
        } != null

    /** A concurrent restore must enter the repository's existing serialized recovery path. */
    suspend fun requiresStartupRecovery(): Boolean {
        val before = session.value
        return before.restoring || hasPendingRestore() || before.restoreEpoch != session.value.restoreEpoch
    }

    /** Call inside the caller's Room transaction when using the policy with other library rows. */
    internal suspend fun readPersistedPolicy(hiddenSites: Set<SiteId>? = null): PrivateLibraryVisibility {
        if (hasPendingRestore()) return RESTORING
        val sites = hiddenSites ?: settings.readPersistedSettings().hiddenSiteIds
        val rows = transactionRunner.read(Select.HiddenLibrary, native = { hidden(it) }) { checkNotNull(dao).readHiddenLibrary() }
        return libraryVisibility(sites, rows)
    }

    internal fun authorize(policy: PrivateLibraryVisibility, before: Session): PrivateLibraryVisibility {
        val current = session.value
        if (before.restoring || current.restoring || current.restoreEpoch != before.restoreEpoch) return RESTORING
        return policy.copy(revealPrivate = before.unlocked && current == before)
    }

    internal suspend fun policyForBulkMutation(): PrivateLibraryVisibility {
        val before = session.value
        val policy = authorize(readPersistedPolicy(), before)
        check(!policy.restoring) { "片库隐私设置正在恢复，请稍后重试" }
        return policy
    }

    fun unlock() {
        if (snapshot()?.restoring == true) return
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
            when {
                current.restoring -> RESTORING
                data == null -> if (hasRestoreJournal) RESTORING else null
                data.epoch != current.restoreEpoch -> RESTORING
                else -> data.policy.copy(revealPrivate = includeUnlocked && current.unlocked)
            }
        }

    suspend fun current(includeUnlocked: Boolean = true): PrivateLibraryVisibility {
        // Callers that can suspend wait for the initial durable policy unless a restore is active.
        if (metadata.value == null && !_session.value.restoring) metadata.filterNotNull().first()
        return checkNotNull(snapshot(includeUnlocked))
    }

    /** Shared storage cannot use the session's unlock or a lagging visibility snapshot. */
    suspend fun hasPersistedPrivateData(): Boolean {
        val before = session.value
        if (before.restoring) return true
        val hasPrivateData = readPersistedPolicy().hasPrivateData
        val after = session.value
        return hasPrivateData || after.restoring || after.restoreEpoch != before.restoreEpoch
    }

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
                withTimeoutOrNull(restoreSyncTimeoutMs) { metadata.first { it?.epoch == epoch } }
            }
        }
    }

    private fun publishRestoreStatus(snapshot: Snapshot) {
        _session.update { current ->
            if (current.restoreEpoch != snapshot.epoch || current.restoring == snapshot.policy.restoring) return@update current
            current.copy(
                unlocked = false,
                revision = current.revision + if (current.unlocked) 1 else 0,
                restoring = snapshot.policy.restoring,
            )
        }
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
