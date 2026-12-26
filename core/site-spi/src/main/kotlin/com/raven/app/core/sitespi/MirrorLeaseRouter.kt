package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class MirrorHostGroup { WEB, API }

/** Snapshot taken under the router's probe mutex after an active lease has been ruled out. */
class MirrorProbePlan internal constructor(
    val routeKey: String,
    val hosts: List<String>,
    val now: Long,
    val cooldownUntil: List<Long>,
)

/**
 * Route-keyed mirror lease router with health fallback (default 10-minute lease).
 * Automatically invalidates and re-selects a healthy mirror whenever `routeKey` changes
 * (e.g., network switch or proxy change) or when the leased host fails.
 */
class MirrorLeaseRouter(
    hosts: List<String>,
    private val leaseDurationMs: Long = DEFAULT_LEASE_DURATION_MS,
    private val failureCooldownMs: Long = DEFAULT_FAILURE_COOLDOWN_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
    val remoteHostGroup: MirrorHostGroup = MirrorHostGroup.WEB,
    private val probeHost: (suspend (host: String) -> Boolean)? = null,
) : HostRouter {

    private data class Lease(
        val routeKey: String,
        val host: String,
        val expiresAtMs: Long,
    )

    private val builtInHosts: List<String> = hosts
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() }
        .distinct()

    @Volatile private var candidates = builtInHosts
    private val probeMutex = Mutex()
    private val stateLock = Any()

    private var activeLease: Lease? = null
    private val failedUntilMs = HashMap<String, Long>()
    private var lastSelectedHost: String? = null
    private val recentSwitches = LinkedHashMap<Pair<String, String>, Long>()

    init {
        require(candidates.isNotEmpty()) { "MirrorLeaseRouter requires at least one candidate host" }
        require(leaseDurationMs > 0L) { "leaseDurationMs must be positive" }
    }

    override fun candidateHosts(): List<String> = candidates

    /** Change routing only. Site descriptors continue to define the credential allowlists. */
    suspend fun replaceRemoteHosts(hosts: List<String>) {
        val updated = if (hosts.isEmpty()) builtInHosts else (hosts + builtInHosts).distinct()
        probeMutex.withLock {
            synchronized(stateLock) {
                if (updated != candidates) {
                    candidates = updated
                    activeLease = null
                    failedUntilMs.clear()
                }
            }
        }
    }

    override fun rewriteUrl(url: String, host: String): String = HostRouter.rewriteUrl(url, host)

    private class Selection(val active: String?, val ordered: List<String>)

    private fun selectionLocked(routeKey: String, now: Long): Selection {
        val hosts = candidates
        val lease = activeLease?.takeIf { it.routeKey == routeKey }
        return checkNotNull(RustParsers.request(642, {
            long(now)
            int(lease?.let { hosts.indexOf(it.host) } ?: -1)
            long(lease?.expiresAtMs ?: Long.MIN_VALUE)
            int(hosts.size)
            hosts.forEach { long(failedUntilMs[it] ?: Long.MIN_VALUE) }
        }) {
            val active = int()
            val order = indices(hosts.size)
            require(order.size == hosts.size && active in -1..hosts.lastIndex)
            Selection(hosts.getOrNull(active), order.map(hosts::get))
        }) { "Rust mirror selection (op 642) unavailable" }
    }

    override suspend fun activeHost(routeKey: String): String = activeHost(routeKey, null)

    /** A batch returns the attempted indices ending in a validated host, or null before any GET. */
    suspend fun activeHost(
        routeKey: String,
        batchProbe: (suspend (MirrorProbePlan) -> List<Int>?)?,
    ): String {
        synchronized(stateLock) {
            if (activeLease != null) selectionLocked(routeKey, clockMs()).active?.let { return it }
        }

        return probeMutex.withLock {
            val checkTime = clockMs()
            if (batchProbe != null) {
                val plan = synchronized(stateLock) {
                    if (activeLease != null) selectionLocked(routeKey, checkTime).active?.let { return@withLock it }
                    MirrorProbePlan(routeKey, candidates, checkTime, candidates.map { failedUntilMs[it] ?: Long.MIN_VALUE })
                }
                batchProbe(plan)?.let { attempts ->
                    require(attempts.isNotEmpty() && attempts.all { it in plan.hosts.indices })
                    val selected = plan.hosts[attempts.last()]
                    synchronized(stateLock) {
                        val now = clockMs()
                        attempts.dropLast(1).forEach { markFailureInternal(plan.hosts[it], now) }
                        failedUntilMs.remove(selected)
                        selectLeaseLocked(selected, routeKey, now)
                    }
                    return@withLock selected
                }
            }
            val selection = synchronized(stateLock) { selectionLocked(routeKey, checkTime) }
            selection.active?.let { return@withLock it }
            val orderedCandidates = selection.ordered

            val probe = probeHost
            val selected = if (probe != null) {
                var picked: String? = null
                for (host in orderedCandidates) {
                    val ok = try {
                        probe.invoke(host)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        RavenLog.d("MirrorLeaseRouter", "Mirror availability check failed")
                        false
                    }
                    if (ok) {
                        picked = host
                        break
                    } else {
                        markFailureInternal(host, checkTime)
                    }
                }
                picked ?: orderedCandidates.first()
            } else {
                orderedCandidates.first()
            }

            synchronized(stateLock) {
                selectLeaseLocked(selected, routeKey, clockMs())
            }
            selected
        }
    }

    override fun reportHostFailure(host: String, routeKey: String, cause: Throwable?) {
        val normalized = host.trim().lowercase(Locale.ROOT)
        val now = clockMs()
        synchronized(stateLock) {
            val matches = activeLease?.host == normalized && (routeKey.isEmpty() || activeLease?.routeKey == routeKey)
            val (until, invalidate) = transition(now, success = false, matches)
            failedUntilMs[normalized] = until
            if (invalidate) activeLease = null
        }
    }

    override fun reportHostSuccess(host: String, routeKey: String) {
        val normalized = host.trim().lowercase(Locale.ROOT)
        val now = clockMs()
        synchronized(stateLock) {
            if (normalized !in candidates) return
            failedUntilMs.remove(normalized)
            selectLeaseLocked(normalized, routeKey, now)
        }
    }

    override fun diagnostics(): HostRouterDiagnostics {
        val now = clockMs()
        return synchronized(stateLock) {
            val cooling = LinkedHashMap<String, Long>()
            val it = failedUntilMs.entries.iterator()
            while (it.hasNext()) {
                val (host, until) = it.next()
                val rem = until - now
                if (rem <= 0L) {
                    it.remove()
                } else {
                    cooling[host] = rem
                }
            }
            val lease = activeLease
            val validLease = lease?.takeIf { now < it.expiresAtMs && it.host !in cooling }
            HostRouterDiagnostics(
                candidateHosts = candidates,
                activeHost = validLease?.host,
                leaseRouteKey = validLease?.routeKey,
                leaseRemainingMs = validLease?.let { (it.expiresAtMs - now).coerceAtLeast(0L) } ?: 0L,
                coolingDownHosts = cooling,
                recentMirrorSwitches = recentSwitches.entries.toList().asReversed().map { (hosts, count) ->
                    MirrorSwitchCount(hosts.first, hosts.second, count)
                },
            )
        }
    }

    override fun resetLease() {
        invalidate()
    }

    fun invalidate() {
        synchronized(stateLock) {
            activeLease = null
            failedUntilMs.clear()
        }
    }

    private fun transition(now: Long, success: Boolean, matches: Boolean = false): Pair<Long, Boolean> =
        checkNotNull(RustParsers.request(643, {
            long(now)
            long(leaseDurationMs)
            long(failureCooldownMs)
            flag(success)
            flag(matches)
        }) { long() to flag() }) { "Rust mirror transition (op 643) unavailable" }

    private fun selectLeaseLocked(host: String, routeKey: String, now: Long) {
        val previous = lastSelectedHost
        if (previous != null && previous != host) {
            val transition = previous to host
            recentSwitches[transition] = (recentSwitches.remove(transition) ?: 0L) + 1L
            if (recentSwitches.size > MAX_SWITCH_HISTORY) {
                recentSwitches.remove(recentSwitches.keys.first())
            }
        }
        lastSelectedHost = host
        activeLease = Lease(routeKey, host, transition(now, success = true).first)
    }

    private fun markFailureInternal(host: String, now: Long) {
        synchronized(stateLock) {
            failedUntilMs[host] = transition(now, success = false).first
        }
    }

    companion object {
        private const val MAX_SWITCH_HISTORY = 12
        const val DEFAULT_LEASE_DURATION_MS: Long = 10 * 60 * 1000L
        const val DEFAULT_FAILURE_COOLDOWN_MS: Long = 2 * 60 * 1000L
    }
}
