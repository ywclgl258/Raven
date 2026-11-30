package com.raven.app.core.database

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** Shared policy for private library data. No persisted value can unlock it. */
class PrivateLibraryAccess(
    private val settings: SettingsDataStore,
    private val dao: PrivateLibraryDao,
    scope: CoroutineScope,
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

    private val metadata = combine(
        settings.settings.map { it.hiddenSiteIds }.distinctUntilChanged(),
        dao.observeHiddenLibrary(),
        ::libraryVisibility,
    ).stateIn(scope, SharingStarted.Eagerly, null)

    fun unlock() {
        _session.update { if (it.restoring) it else it.copy(unlocked = true) }
    }

    fun lock() {
        _session.update { if (it.unlocked) it.copy(unlocked = false, revision = it.revision + 1) else it }
    }

    fun observe(includeUnlocked: Boolean = true): Flow<PrivateLibraryVisibility> =
        combine(metadata, session) { data, current -> data.withSession(current, includeUnlocked) }
            .filterNotNull().distinctUntilChanged()

    fun snapshot(includeUnlocked: Boolean = true): PrivateLibraryVisibility? =
        metadata.value.withSession(session.value, includeUnlocked)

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
                try {
                    val expected = libraryVisibility(settings.readPersistedSettings().hiddenSiteIds, dao.readHiddenLibrary())
                    withTimeout(restoreSyncTimeoutMs) { metadata.first { it == expected } }
                } catch (timeout: TimeoutCancellationException) {
                    RavenLog.e(
                        TAG,
                        "Timed out waiting for private library visibility sync after restore; keeping locked state",
                        timeout,
                    )
                    _session.update { it.copy(unlocked = false) }
                } catch (error: Exception) {
                    RavenLog.e(
                        TAG,
                        "Failed waiting for private library visibility sync after restore; keeping locked state",
                        error,
                    )
                    _session.update { it.copy(unlocked = false) }
                } finally {
                    _session.update { it.copy(unlocked = false, restoring = false) }
                }
            }
        }
    }

    private fun PrivateLibraryVisibility?.withSession(current: Session, includeUnlocked: Boolean): PrivateLibraryVisibility? =
        if (current.restoring) RESTORING else this?.copy(revealPrivate = includeUnlocked && current.unlocked)

    private companion object {
        const val TAG = "PrivateLibraryAccess"
        const val DEFAULT_RESTORE_SYNC_TIMEOUT_MS = 10_000L
        val RESTORING = PrivateLibraryVisibility(emptySet(), emptySet(), emptyMap(), restoring = true)
    }
}

data class PrivateLibraryVisibility internal constructor(
    val hiddenSiteIds: Set<SiteId>,
    private val hiddenShelfIds: Set<String>,
    private val hiddenMediaIds: Map<SiteId, Set<String>>,
    val revealPrivate: Boolean = false,
    val restoring: Boolean = false,
) {
    val hasPrivateData: Boolean get() = hiddenSiteIds.isNotEmpty() || hiddenShelfIds.isNotEmpty()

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
