package com.raven.app.core.model

private const val SMART_MIN_CHECK_INTERVAL_MS: Long = 6L * 3_600_000L
private const val SMART_DEFAULT_CHECK_INTERVAL_MS: Long = 12L * 3_600_000L
private const val SMART_MAX_CHECK_INTERVAL_MS: Long = 14L * 86_400_000L

/**
 * Komikku-style adaptive update cadence estimator shared by tag subscriptions and series follows.
 *
 * Returns `(nextAvgUpdateIntervalMs, nextCheckAfterMs)`:
 * - when new content is discovered, blends the observed interval into an exponential moving average
 *   and schedules the next background check slightly early (85% of the average interval);
 * - when no new content is found, gently backs off up to [SMART_MAX_CHECK_INTERVAL_MS] to avoid
 *   unnecessary polling and rate-limiting across sites.
 */
fun computeSmartUpdateSchedule(
    previousLastCheckedAt: Long?,
    previousAvgIntervalMs: Long?,
    discoveredCount: Int,
    nowMs: Long,
): Pair<Long?, Long> {
    if (discoveredCount > 0) {
        val observed = if (previousLastCheckedAt != null && nowMs > previousLastCheckedAt) {
            (nowMs - previousLastCheckedAt).coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
        } else {
            previousAvgIntervalMs?.coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
                ?: SMART_DEFAULT_CHECK_INTERVAL_MS
        }
        val nextAvg = if (previousAvgIntervalMs != null && previousAvgIntervalMs > 0L) {
            ((previousAvgIntervalMs * 2L + observed) / 3L)
                .coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
        } else {
            observed
        }
        val nextDelay = ((nextAvg * 85L) / 100L)
            .coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
        return nextAvg to (nowMs + nextDelay)
    }

    val baseInterval = previousAvgIntervalMs
        ?.takeIf { it > 0L }
        ?.coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
        ?: SMART_DEFAULT_CHECK_INTERVAL_MS
    val backedOff = ((baseInterval * 125L) / 100L)
        .coerceIn(SMART_MIN_CHECK_INTERVAL_MS, SMART_MAX_CHECK_INTERVAL_MS)
    return previousAvgIntervalMs to (nowMs + backedOff)
}
