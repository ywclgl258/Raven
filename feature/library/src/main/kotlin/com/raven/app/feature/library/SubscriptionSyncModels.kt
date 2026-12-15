package com.raven.app.feature.library

import com.raven.app.core.model.TagSubscription

/**
 * Result summary of checking a single tag subscription or saved search source.
 */
data class SourceCheckOutcome(
    val sourceId: String = "",
    val newlyDiscovered: Int = 0,
    val establishedBaseline: Boolean = false,
    val failed: Boolean = false,
    val skipped: Boolean = false,
    /** The catalogue came back empty or truncated; no baseline or inbox write happened. */
    val incompleteCatalog: Boolean = false,
)

/**
 * Aggregated result of a full subscription + saved-search refresh pass.
 */
data class SubscriptionSyncSummary(
    val totalSources: Int = 0,
    val newlyDiscoveredCount: Int = 0,
    val baselinedSourceCount: Int = 0,
    val failedSourceCount: Int = 0,
    val skippedSourceCount: Int = 0,
    /** Follows whose catalogue was empty or truncated; the next check retries them. */
    val incompleteSourceCount: Int = 0,
) {
    fun toStatusMessage(): String = buildString {
        val checkedSources = (totalSources - skippedSourceCount).coerceAtLeast(0)
        when {
            totalSources == 0 -> return "暂无可检查的订阅或追更作品"
            checkedSources == 0 && skippedSourceCount > 0 ->
                return "所有 $skippedSourceCount 个来源均已跳过"
            failedSourceCount == checkedSources && checkedSources > 0 ->
                return "检查失败，$failedSourceCount 个来源均未更新，请稍后重试"
            newlyDiscoveredCount > 0 -> append("发现 $newlyDiscoveredCount 条新内容")
            baselinedSourceCount > 0 -> append("已为 $baselinedSourceCount 个来源建立首次基线")
            else -> append("检查完成，暂无新内容")
        }
        if (newlyDiscoveredCount > 0 && baselinedSourceCount > 0) {
            append("，另有 $baselinedSourceCount 个来源建立基线")
        }
        if (skippedSourceCount > 0) {
            append("（已跳过 $skippedSourceCount 个来源）")
        }
        if (failedSourceCount > 0) {
            append("（$failedSourceCount 个来源刷新失败）")
        }
        if (incompleteSourceCount > 0) {
            append("（$incompleteSourceCount 个追更目录不完整，已保留进度）")
        }
    }
}

private const val SMART_MIN_CHECK_INTERVAL_MS: Long = 6L * 3_600_000L
private const val SMART_DEFAULT_CHECK_INTERVAL_MS: Long = 12L * 3_600_000L
private const val SMART_MAX_CHECK_INTERVAL_MS: Long = 14L * 86_400_000L

/**
 * Komikku-style adaptive update cadence estimator.
 *
 * Returns `(nextAvgUpdateIntervalMs, nextCheckAfterMs)`:
 * - When new content is discovered, blends the observed interval into an exponential moving average
 *   and schedules the next background check slightly early (85% of the average interval).
 * - When no new content is found, gently backs off up to [SMART_MAX_CHECK_INTERVAL_MS] to avoid
 *   unnecessary polling and 429 rate-limiting across 25 sites.
 */
internal fun computeSmartUpdateSchedule(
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

internal fun shouldSkipTagSubscription(
    sub: TagSubscription,
    hasUnread: Boolean,
    nowMs: Long,
    forceRefresh: Boolean,
): Boolean {
    if (forceRefresh) return false
    // Never skip a brand-new subscription that has not established its persistent baseline yet.
    if (sub.lastCheckedAt == null) return false
    if (hasUnread) return true
    val nextAfter = sub.nextCheckAfterMs
    if (nextAfter != null && nowMs < nextAfter) return true
    return false
}
