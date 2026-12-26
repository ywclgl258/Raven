package com.raven.app.feature.library

import com.raven.app.core.common.NativeWorkQueue
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteSessionStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow

/** Shares active checks between passes while leaving each check owned by its caller. */
internal class SubscriptionChecks(
    private val sessions: SiteSessionStore? = null,
    private val routeEpoch: StateFlow<Long>? = null,
) {
    private data class Source(
        val kind: InboxSourceKind,
        val id: String,
        val route: Long?,
        val sessions: Map<SiteId, Long>,
    )

    private fun session(site: SiteId) = sessions?.let { it.authEpoch(site) + it.challengeEpoch(site) } ?: 0L

    private val inFlight = ConcurrentHashMap<Source, CompletableDeferred<SourceCheckOutcome?>>()
    private val permits = NativeWorkQueue(SubscriptionSyncRunner.MAX_CONCURRENT_CHECKS)

    suspend fun run(
        kind: InboxSourceKind,
        id: String,
        siteIds: List<SiteId> = emptyList(),
        check: suspend (isCurrent: (SiteId) -> Boolean) -> SourceCheckOutcome,
    ): SourceCheckOutcome {
        val source = Source(kind, id, routeEpoch?.value, siteIds.associateWith(::session))
        fun isCurrent(site: SiteId) = source.route == routeEpoch?.value && source.sessions[site] == session(site)
        while (true) {
            val completion = CompletableDeferred<SourceCheckOutcome?>()
            val active = inFlight.putIfAbsent(source, completion)
            if (active != null) {
                // A cancelled owner leaves the check available to a surviving caller.
                active.await()?.let { return it }
                continue
            }
            try {
                return permits.withPermit { check(::isCurrent) }.also { completion.complete(it) }
            } finally {
                inFlight.remove(source, completion)
                completion.complete(null)
            }
        }
    }
}

internal suspend fun <T, R> List<T>.mapSubscriptionChecks(check: suspend (T) -> R): List<R> = coroutineScope {
    val nextIndex = AtomicInteger()
    List(size.coerceAtMost(SubscriptionSyncRunner.MAX_CONCURRENT_CHECKS)) {
        async {
            buildList {
                while (true) {
                    val index = nextIndex.getAndIncrement()
                    if (index >= this@mapSubscriptionChecks.size) break
                    add(check(this@mapSubscriptionChecks[index]))
                }
            }
        }
    }.awaitAll().flatten()
}
