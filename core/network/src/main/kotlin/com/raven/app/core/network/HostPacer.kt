package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.SitePacingPolicy
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong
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
            RustParsers.request(42, {
                long(now)
                long(next)
                long(cooldown)
                long(gapMs)
                int(burst)
            }) {
                long().also { require(it >= 0) } to long().also { require(it >= now) }
            } ?: reserveFallback(now, next, cooldown, gapMs, burst)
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

    private fun reserveFallback(now: Long, next: Long, cooldown: Long, gap: Long, burst: Int): Pair<Long, Long> {
        val allowance = if (now < cooldown + BURST_RECOVERY_MS) 0L else (burst.coerceAtLeast(1) - 1) * gap
        val theoretical = maxOf(now, next)
        return (maxOf(now, theoretical - allowance) - now).coerceAtLeast(0L) to (theoretical + gap)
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
        val clampedJitter = jitterFraction.coerceIn(0.0, 0.5)
        val factor = if (clampedJitter <= 0.0) {
            1.0
        } else {
            Random.nextDouble(1.0 - clampedJitter, 1.0 + clampedJitter)
        }
        val effectiveGap = (baseGapMs * factor).roundToLong().coerceAtLeast(1L)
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
                ?: reserveFallback(now, next, cooldown, image.kotlinGap(), 1)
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
        fun nativeReservation(now: Long, next: Long, cooldown: Long): Pair<Long, Long>? =
            RustParsers.request(611, {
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
            }

        fun kotlinGap(): Long {
            val base = if (requestHost || (mediaHost && paceImages)) {
                interval.coerceAtLeast(MIN_BROWSER_IMAGE_GAP_MS)
            } else DEFAULT_CDN_IMAGE_GAP_MS
            val factor = (1.0 - DEFAULT_JITTER_FRACTION) + sample * (2.0 * DEFAULT_JITTER_FRACTION)
            return (base * factor).roundToLong().coerceAtLeast(1L)
        }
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
            val targetMs = now + cooldownMs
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
    ): Long {
        if (kind == SiteRequestKind.PROBE || descriptor == null) return 0L
        val isImage = kind == SiteRequestKind.IMAGE || BrowserHeaders.isImagePath(encodedPath)
        val requestHost = descriptor.matchesRequestHost(host)
        val imageHostRequested = !requestHost && isImage && pacingPolicy.paceImageHosts && descriptor.matchesMediaHost(host)
        RustParsers.request(41, {
            text(kind.name)
            flag(requestHost)
            flag(imageHostRequested)
            flag(isImage)
            flag(pacingPolicy.paceImageHosts)
            flag(pacingPolicy.paceMediaRequests)
            flag(burstable)
            long(descriptor.networkProfile.pageIntervalMs)
            long(descriptor.networkProfile.imageIntervalMs)
        }) {
            long().also { require(it >= 0L) } to int().also { require(it in 1..3) }
        }?.let { (gap, burst) -> return pace(host, gap, burst) }
        if (!requestHost && !imageHostRequested) return 0L
        if (kind == SiteRequestKind.MEDIA && !pacingPolicy.paceMediaRequests) return 0L
        val gapMs = when {
            kind == SiteRequestKind.MEDIA -> descriptor.networkProfile.pageIntervalMs
            isImage -> descriptor.networkProfile.imageIntervalMs
            else -> descriptor.networkProfile.pageIntervalMs
        }
        // Only document/API loads burst; image and media schedules keep their existing cadence.
        val documentLoad = kind == SiteRequestKind.PAGE || kind == SiteRequestKind.API
        val burst = if (burstable && documentLoad && !isImage) pageBurstFor(gapMs) else 1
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

        /** Sites that declare a 1 s+ page interval keep strict one-at-a-time pacing. */
        internal fun pageBurstFor(gapMs: Long): Int = when {
            gapMs >= 1_000L -> 1
            gapMs > 500L -> 2
            else -> 3
        }
    }
}
