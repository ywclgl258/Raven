package com.raven.app.feature.library

import com.raven.app.core.model.InboxSourceKind
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Shares active checks between passes while leaving each check owned by its caller. */
internal class SubscriptionChecks {
    private data class Source(val kind: InboxSourceKind, val id: String)

    private val inFlight = ConcurrentHashMap<Source, CompletableDeferred<SourceCheckOutcome?>>()
    private val permits = Semaphore(SubscriptionSyncRunner.MAX_CONCURRENT_CHECKS)

    suspend fun run(kind: InboxSourceKind, id: String, check: suspend () -> SourceCheckOutcome): SourceCheckOutcome {
        val source = Source(kind, id)
        while (true) {
            val completion = CompletableDeferred<SourceCheckOutcome?>()
            val active = inFlight.putIfAbsent(source, completion)
            if (active != null) {
                // A cancelled owner leaves the check available to a surviving caller.
                active.await()?.let { return it }
                continue
            }
            try {
                return permits.withPermit { check() }.also { completion.complete(it) }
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
