package com.raven.app.core.security

import com.raven.app.core.model.SiteId
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Owns the per-site auth epochs, the shared mutation monitor and post-release listener dispatch.
 *
 * [mutate] serializes mutations under the vault's monitor; account-change listeners fire only after
 * the monitor is released because they evict caches that may re-enter the vault. A nesting guard
 * lets a mutation call another default interface implementation without dispatching mid-mutation.
 */
internal class SessionVaultEpochs(private val lock: Any) {
    private val flows = HashMap<SiteId, MutableStateFlow<Long>>()
    private val accountChangeListeners = CopyOnWriteArrayList<(SiteId) -> Unit>()
    private val pendingEpochListeners = LinkedHashSet<SiteId>()
    private val mutationDepth: ThreadLocal<Int> = ThreadLocal.withInitial { 0 }

    fun epoch(siteId: SiteId): Long = synchronized(lock) {
        flows[siteId.accountId]?.value ?: 0L
    }

    fun flow(siteId: SiteId): StateFlow<Long> = synchronized(lock) {
        flowLocked(siteId.accountId).asStateFlow()
    }

    fun <T> mutate(block: () -> T): T {
        val outermost = mutationDepth.get() == 0
        mutationDepth.set((mutationDepth.get() ?: 0) + 1)
        try {
            return synchronized(lock, block)
        } finally {
            mutationDepth.set((mutationDepth.get() ?: 0) - 1)
            if (outermost) dispatchPending()
        }
    }

    /** Requires [lock] held by the caller. */
    fun bumpLocked(siteId: SiteId): Long {
        val flow = flowLocked(siteId.accountId)
        val next = flow.value + 1L
        flow.value = next
        pendingEpochListeners.add(siteId.accountId)
        return next
    }

    /** Account ids whose epoch flow was ever materialized (for clear-all notifications). */
    fun knownAccountIds(): Set<SiteId> = synchronized(lock) { flows.keys.toSet() }

    fun addListener(listener: (SiteId) -> Unit) {
        accountChangeListeners.add(listener)
    }

    private fun dispatchPending() {
        val moved: List<SiteId>
        synchronized(lock) {
            if (pendingEpochListeners.isEmpty()) return
            moved = pendingEpochListeners.toList()
            pendingEpochListeners.clear()
        }
        for (accountId in moved) {
            for (listener in accountChangeListeners) {
                runCatching { listener(accountId) }
            }
        }
    }

    private fun flowLocked(siteId: SiteId): MutableStateFlow<Long> =
        flows.getOrPut(siteId) { MutableStateFlow(0L) }
}
