package com.raven.app.feature.library

import com.raven.app.core.common.NativeScheduling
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
        val onlyIncomplete = newlyDiscoveredCount == 0 && baselinedSourceCount == 0 && incompleteSourceCount > 0
        when {
            totalSources == 0 -> return "暂无可检查的订阅或追更作品"
            checkedSources == 0 && skippedSourceCount > 0 ->
                return "所有 $skippedSourceCount 个来源均已跳过"
            failedSourceCount == checkedSources && checkedSources > 0 ->
                return "检查失败，$failedSourceCount 个来源均未更新，请稍后重试"
            // "暂无新内容" would contradict a catalogue the site could not finish sending.
            onlyIncomplete -> append("$incompleteSourceCount 个追更目录不完整，稍后自动重试")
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
        if (incompleteSourceCount > 0 && !onlyIncomplete) {
            append("（$incompleteSourceCount 个追更目录不完整，已保留进度）")
        }
    }
}


internal fun shouldSkipTagSubscription(
    sub: TagSubscription,
    hasUnread: Boolean,
    nowMs: Long,
    forceRefresh: Boolean,
): Boolean = shouldSkipSubscription(
    if (sub.lastCheckedAt == null) 0 else 1, hasUnread, nowMs, forceRefresh, sub.nextCheckAfterMs,
)

internal fun shouldSkipSubscription(
    kind: Int,
    hasUnread: Boolean,
    nowMs: Long,
    forceRefresh: Boolean,
    nextCheckAfterMs: Long?,
    title: String = "",
): Boolean = NativeScheduling.subscription(kind, hasUnread, forceRefresh, nowMs, nextCheckAfterMs, title)
