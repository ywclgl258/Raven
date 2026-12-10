package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteId
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide single-flight guard for automatically opening the visible challenge page.
 *
 * One challenge rejection can surface from several concurrent requests, so the first caller opens
 * the verification screen and the rest stay quiet. A site is also not reopened for [cooldownMs]
 * after an attempt, which keeps a cancelled or failed verification from bouncing the user straight
 * back into the same page. The guard stores only attempt timestamps, never challenge material.
 */
class ChallengeAutoOpenGate(private val cooldownMs: Long = DEFAULT_COOLDOWN_MS) {

    private val lastAttempts = ConcurrentHashMap<String, Long>()

    /** Reserves the single automatic opening for [siteId]; false when one is already in flight. */
    fun tryAcquire(siteId: SiteId, nowMs: Long): Boolean {
        val key = siteId.value
        val last = lastAttempts[key]
        // A backwards clock yields a negative interval, which must not suppress a real attempt.
        if (last != null && nowMs - last in 0 until cooldownMs) return false
        lastAttempts[key] = nowMs
        return true
    }

    fun clear(siteId: SiteId) {
        lastAttempts.remove(siteId.value)
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS: Long = 5L * 60L * 1_000L

        /** Shared by the reader and player surfaces so both respect the same cooldown. */
        val shared: ChallengeAutoOpenGate = ChallengeAutoOpenGate()
    }
}
