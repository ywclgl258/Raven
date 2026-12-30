package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePacingPolicy
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Non-blocking suspend coroutine per-host start-time rate pacer (`Mutex + delay`, ZERO `Thread.sleep`).
 *
 * Staggers request dispatch starts per host without holding any OkHttp dispatcher thread and
 * responds immediately to coroutine cancellation. Only registered site request hosts are paced;
 * external media CDNs, update hosts, and fast mirror probes bypass pacing. Sites whose media
 * endpoints share the page rate-limit budget opt in declaratively via [SitePacingPolicy.paceMediaRequests].
 */
class HostPacer(
    private val clockMs: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos) },
    private val delayFn: suspend (Long) -> Unit = { ms -> delay(ms) },
    private val maxSlots: Int = DEFAULT_MAX_SLOTS,
) {
    private class HostSlot {
        val mutex = Mutex()
        @Volatile var nextSlotMs: Long = 0L
        @Volatile var lastUsedMs: Long = 0L
        @Volatile var cooldownVersion: Long = 0L
        var cooldownUntilMs: Long = NEVER_PENALIZED
    }

    init {
        require(maxSlots > 0) { "maxSlots must be positive" }
    }

    private val slots = ConcurrentHashMap<String, HostSlot>()
    private val waits = AtomicLong()

    /** Number of requests that entered a pacing delay during this process. */
    val waitCount: Long get() = waits.get()

    internal val trackedHostCount: Int get() = slots.size

    /**
     * Reserves the next start slot for [host] separated by [gapMs] and suspends via [delayFn]
     * outside the mutex until the reserved start time arrives.
     *
     * [burst] works like a browser opening a page: up to [burst] requests to an idle host start at
     * once, then the host returns to one start per [gapMs], so the long-run rate never changes
     * (GCRA token bucket; `burst = 1` is the strict one-at-a-time schedule). A host that was
     * penalized loses its burst for [BURST_RECOVERY_MS] after the cooldown ends.
     *
     * @return the number of milliseconds waited (0 if immediately dispatched).
     */
    suspend fun pace(host: String, gapMs: Long, burst: Int = 1): Long {
        if (gapMs <= 0L) return 0L
        return schedule(host) { now, next, cooldown ->
            checkNotNull(RustParsers.request(42, {
                long(now)
                long(next)
                long(cooldown)
                long(gapMs)
                int(burst)
            }) {
                long().also { require(it >= 0) } to long().also { require(it >= now) }
            }) { "Rust host reservation (op 42) unavailable" }
        }
    }

    private suspend inline fun schedule(host: String, reserve: (Long, Long, Long) -> Pair<Long, Long>): Long {
        val normalizedHost = host.trim().lowercase(Locale.ROOT)
        if (normalizedHost.isEmpty()) return 0L
        val slot = getOrCreateSlot(normalizedHost)
        var totalWaitMs = 0L
        while (true) {
            val (waitMs, cooldownVersion) = slot.mutex.withLock {
                val now = clockMs()
                val (wait, next) = reserve(now, slot.nextSlotMs, slot.cooldownUntilMs)
                slot.nextSlotMs = next
                slot.lastUsedMs = now
                wait to slot.cooldownVersion
            }
            if (waitMs > 0L) {
                if (totalWaitMs == 0L) waits.incrementAndGet()
                totalWaitMs += waitMs
                delayFn(waitMs)
            }
            if (cooldownVersion == slot.cooldownVersion) return totalWaitMs
        }
    }

    /**
     * Reserves the next start slot for [host] separated by [baseGapMs] with browser-like
     * `±jitterFraction` timing variance so parallel fetches never fire lockstep bursts.
     */
    suspend fun paceWithJitter(
        host: String,
        baseGapMs: Long,
        jitterFraction: Double = DEFAULT_JITTER_FRACTION,
    ): Long {
        if (baseGapMs <= 0L) return 0L
        val sample = if (jitterFraction > 0) Random.nextDouble() else 0.0
        val effectiveGap = checkNotNull(RustParsers.request(658, {
            text("JITTER")
            long(baseGapMs)
            long(jitterFraction.toBits())
            long(sample.toBits())
        }) { long().also { require(it > 0) } }) { "Rust host jitter unavailable" }
        return pace(host, effectiveGap)
    }

    /**
     * Browser-native staggered pacing for multi-thread gallery image requests.
     * Registered site hosts obey `imageIntervalMs` (floored at [MIN_BROWSER_IMAGE_GAP_MS]);
     * external image CDNs use a light [DEFAULT_CDN_IMAGE_GAP_MS] micro-stagger with jitter.
     */
    suspend fun paceForImageWithJitter(
        host: String,
        descriptor: SiteDescriptor?,
        pacingPolicy: SitePacingPolicy = SitePacingPolicy.Default,
    ): Long {
        val requestHost = descriptor?.matchesRequestHost(host) == true
        val image = ImagePacing(
            requestHost,
            !requestHost && pacingPolicy.paceImageHosts && descriptor?.matchesMediaHost(host) == true,
            pacingPolicy.paceImageHosts,
            descriptor?.networkProfile?.imageIntervalMs ?: 0L,
            Random.nextDouble(),
        )
        return schedule(host) { now, next, cooldown ->
            image.nativeReservation(now, next, cooldown)
        }
    }

    // One random sample survives any re-reservations triggered by a cooldown.
    internal data class ImagePacing(
        val requestHost: Boolean,
        val mediaHost: Boolean,
        val paceImages: Boolean,
        val interval: Long,
        val sample: Double,
    ) {
        fun nativeReservation(now: Long, next: Long, cooldown: Long): Pair<Long, Long> =
            checkNotNull(RustParsers.request(611, {
                long(now)
                long(next)
                long(cooldown)
                flag(requestHost)
                flag(mediaHost)
                flag(paceImages)
                long(interval)
                long(sample.toBits())
            }) {
                long().also { require(it >= 0) } to long().also { require(it >= maxOf(now, next)) }
            }) { "Rust image reservation (op 611) unavailable" }

    }

    /**
     * Advances the next dispatch slot for [host] by [cooldownMs] when upstream signals HTTP
     * 429/503/509 throttling so all concurrent workers immediately back off together.
     */
    suspend fun penalize(host: String, cooldownMs: Long) {
        val normalizedHost = host.trim().lowercase(Locale.ROOT)
        if (normalizedHost.isEmpty() || cooldownMs <= 0L) return
        val slot = getOrCreateSlot(normalizedHost)
        slot.mutex.withLock {
            val now = clockMs()
            val targetMs = checkNotNull(RustParsers.request(658, {
                text("PENALTY")
                long(now)
                long(slot.cooldownUntilMs)
                long(cooldownMs)
            }) { long().also { require(it >= slot.cooldownUntilMs) } }) { "Rust host cooldown unavailable" }
            if (targetMs > slot.cooldownUntilMs) {
                // Invalidate pending reservations so they reserve staggered slots after cooldown.
                slot.cooldownUntilMs = targetMs
                slot.nextSlotMs = targetMs
                slot.cooldownVersion++
            }
            slot.lastUsedMs = now
        }
    }

    /**
     * Computes whether a request to [host] / [encodedPath] for [descriptor] should be paced and
     * suspends accordingly. Unregistered/CDN hosts and [SiteRequestKind.PROBE] are never paced;
     * [SiteRequestKind.MEDIA] is paced only when [pacingPolicy] opts in declaratively.
     * [burstable] marks anonymous read-only page/API loads that may start together on an idle host;
     * account-scoped requests and writes always keep the strict schedule.
     */
    suspend fun paceForRequest(
        host: String,
        encodedPath: String,
        kind: SiteRequestKind,
        descriptor: SiteDescriptor?,
        pacingPolicy: SitePacingPolicy = SitePacingPolicy.Default,
        burstable: Boolean = false,
    ): Long = scheduleRequest(host, encodedPath, kind, descriptor, pacingPolicy, burstable = burstable)

    internal suspend fun paceForRequest(
        host: String,
        encodedPath: String,
        request: SiteHttpRequest,
        descriptor: SiteDescriptor?,
        pacingPolicy: SitePacingPolicy,
    ): Long = scheduleRequest(host, encodedPath, request.kind, descriptor, pacingPolicy, request = request)

    private suspend fun scheduleRequest(
        host: String,
        encodedPath: String,
        kind: SiteRequestKind,
        descriptor: SiteDescriptor?,
        pacingPolicy: SitePacingPolicy,
        request: SiteHttpRequest? = null,
        burstable: Boolean = false,
    ): Long {
        if (descriptor == null) return 0L
        val operation = if (request == null) 41 else 658
        val (gapMs, burst) = checkNotNull(RustParsers.request(operation, {
            if (request != null) {
                text("REQUEST")
                text(request.method.name)
                flag(request.authEpoch != null)
                flag(request.headers.keys.any { CrossHostCredentialGuardInterceptor.isCredentialHeader(it) })
            }
            text(kind.name)
            flag(descriptor.matchesRequestHost(host))
            flag(descriptor.matchesMediaHost(host))
            flag(BrowserHeaders.isImagePath(encodedPath))
            flag(pacingPolicy.paceImageHosts)
            flag(pacingPolicy.paceMediaRequests)
            if (request == null) flag(burstable)
            long(descriptor.networkProfile.pageIntervalMs)
            long(descriptor.networkProfile.imageIntervalMs)
        }) {
            long().also { require(it >= 0L) } to int().also { require(it in 1..3) }
        }) { "Rust request pacing unavailable" }
        return pace(host, gapMs, burst)
    }

    fun reset() {
        slots.clear()
    }

    private fun getOrCreateSlot(normalizedHost: String): HostSlot {
        slots[normalizedHost]?.let { return it }
        if (slots.size >= maxSlots) {
            pruneIdleSlots(now = clockMs(), keepHost = normalizedHost)
        }
        return slots.computeIfAbsent(normalizedHost) { HostSlot() }
    }

    private fun pruneIdleSlots(now: Long, keepHost: String) {
        val candidates = ArrayList<Pair<String, HostSlot>>()
        for ((host, slot) in slots.entries) {
            if (host == keepHost) continue
            if (!slot.mutex.isLocked && slot.nextSlotMs <= now) {
                candidates.add(host to slot)
            }
        }
        if (candidates.isEmpty()) return
        candidates.sortBy { it.second.lastUsedMs }
        val targetSize = (maxSlots * 3 / 4).coerceAtLeast(1)
        for ((host, slot) in candidates) {
            if (slots.size < targetSize) break
            if (!slot.mutex.isLocked && slot.nextSlotMs <= now) {
                slots.remove(host, slot)
            }
        }
    }

    companion object {
        private val startNanos = System.nanoTime()

        const val DEFAULT_MAX_SLOTS: Int = 256
        const val MIN_BROWSER_IMAGE_GAP_MS: Long = 60L
        const val DEFAULT_CDN_IMAGE_GAP_MS: Long = 45L
        const val DEFAULT_JITTER_FRACTION: Double = 0.25
        const val BURST_RECOVERY_MS: Long = 60_000L
        /** The pacer clock starts near 0 at process start, so "no cooldown yet" needs its own sentinel. */
        private const val NEVER_PENALIZED: Long = Long.MIN_VALUE / 2
    }
}
