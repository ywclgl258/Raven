package com.raven.app.feature.library

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.sitespi.SiteRegistry

data class SmartShelfRuleBadge(
    val text: String,
    val accent: Boolean = false,
)

/**
 * Unified rule summary pills shared by [SmartShelfSummaryCard] and [ShelfHeaderActionsCard]
 * so combined [SmartShelf.filterSpec] rules never fall back to stale legacy [SmartShelf.rule] labels.
 */
fun buildSmartShelfRuleBadges(
    smart: SmartShelf,
    siteLabel: String? = null,
    siteLabels: Map<SiteId, String> = emptyMap(),
): List<SmartShelfRuleBadge> {
    val spec = smart.filterSpec
    if (!spec.isEmpty) {
        return buildList {
            add(SmartShelfRuleBadge("组合规则", accent = true))
            if (spec.includeTags.isNotEmpty()) {
                val preview = spec.includeTags.take(2).joinToString("、")
                val suffix = if (spec.includeTags.size > 2) " +${spec.includeTags.size - 2}" else ""
                add(SmartShelfRuleBadge("含 $preview$suffix"))
            }
            if (spec.excludeTags.isNotEmpty()) {
                add(SmartShelfRuleBadge("排 ${spec.excludeTags.size} 标签"))
            }
            if (spec.mediaKinds.isNotEmpty()) {
                val labels = spec.mediaKinds.mapNotNull { raw ->
                    runCatching { MediaKind.valueOf(raw).displayLabel() }.getOrNull()
                }
                if (labels.isNotEmpty()) {
                    add(SmartShelfRuleBadge(labels.joinToString("/")))
                }
            }
            if (spec.siteIds.isNotEmpty()) {
                val label = if (spec.siteIds.size == 1) {
                    val only = SiteId.of(spec.siteIds.first())
                    siteLabels[only] ?: siteLabel ?: only.value
                } else {
                    "${spec.siteIds.size} 站点"
                }
                add(SmartShelfRuleBadge(label))
            }
            if (spec.offlineOnly) {
                add(SmartShelfRuleBadge("仅离线"))
            }
            when (spec.completedState.uppercase()) {
                "UNFINISHED" -> add(SmartShelfRuleBadge("未完成"))
                "COMPLETED" -> add(SmartShelfRuleBadge("已完成"))
                "UNSEEN" -> add(SmartShelfRuleBadge("未开始"))
            }
            if (spec.updatedWithinDays > 0) {
                add(SmartShelfRuleBadge("近 ${spec.updatedWithinDays} 天"))
            }
        }
    }
    return buildList {
        add(SmartShelfRuleBadge(smart.rule.displayLabel(), accent = true))
        smart.mediaKindFilter?.let { add(SmartShelfRuleBadge(it.displayLabel())) }
        val resolvedSite = siteLabel ?: smart.siteIdFilter?.let { siteLabels[it] ?: it.value }
        resolvedSite?.takeIf { it.isNotBlank() }?.let { add(SmartShelfRuleBadge(it)) }
    }
}

/**
 * Resolves whether a [WatchProgress] entry belongs to an audio-first site without hardcoding [SiteId].
 */
fun SiteRegistry.resolveWatchMediaKind(siteId: SiteId, quality: String? = null): MediaKind {
    val storedAudio = quality?.startsWith("track:") == true &&
        quality.length > 6 && quality.substring(6).all { it in '0'..'9' }
    return if (storedAudio || knownDescriptor(siteId)?.primaryKind == MediaKind.AUDIO) MediaKind.AUDIO else MediaKind.VIDEO
}

data class SiteFilterOption(
    val siteId: SiteId,
    val label: String,
    val primaryKind: MediaKind? = null,
)

/**
 * Resolves a human-friendly site label dynamically via [SiteRegistry].
 */
fun SiteRegistry.displayNameFor(siteId: SiteId): String {
    if (siteId.isLocal) return "本地库"
    val name = knownDescriptor(siteId)?.shortName?.takeIf { it.isNotBlank() } ?: siteId.value
    return if (isRetired(siteId)) "$name (已归档)" else name
}

/**
 * Builds deterministic site filter options for any collection of present [SiteId]s using [SiteRegistry].
 */
fun SiteRegistry.buildSiteFilterOptions(
    presentSiteIds: Collection<SiteId>,
    includeAllRegistered: Boolean = false,
    kindFilter: MediaKind? = null,
): List<SiteFilterOption> {
    val ordered = linkedMapOf<SiteId, SiteFilterOption>()
    val descriptors = if (kindFilter == null) {
        allDescriptors()
    } else {
        allDescriptors().filter { kindFilter in it.supportedKinds || it.primaryKind == kindFilter }
    }
    if (includeAllRegistered) {
        for (descriptor in descriptors) {
            ordered[descriptor.id] = SiteFilterOption(
                siteId = descriptor.id,
                label = descriptor.shortName,
                primaryKind = descriptor.primaryKind,
            )
        }
        ordered[SiteId.LOCAL] = SiteFilterOption(
            siteId = SiteId.LOCAL,
            label = "本地库",
            primaryKind = null,
        )
    } else {
        val presentSet = presentSiteIds.toSet()
        for (descriptor in descriptors) {
            if (descriptor.id in presentSet) {
                ordered[descriptor.id] = SiteFilterOption(
                    siteId = descriptor.id,
                    label = descriptor.shortName,
                    primaryKind = descriptor.primaryKind,
                )
            }
        }
        for (siteId in presentSiteIds) {
            if (siteId !in ordered) {
                ordered[siteId] = SiteFilterOption(
                    siteId = siteId,
                    label = displayNameFor(siteId),
                    primaryKind = knownDescriptor(siteId)?.primaryKind,
                )
            }
        }
    }
    return ordered.values.toList()
}

/**
 * Pure Kotlin, API-24-compatible relative time label using epoch arithmetic.
 */
fun formatRelativeTime(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (epochMs <= 0L) return ""
    val diffMs = (nowMs - epochMs).coerceAtLeast(0L)
    val minutes = diffMs / 60_000L
    val hours = diffMs / 3_600_000L
    val days = diffMs / 86_400_000L
    // v4.0: relative labels stay short-lived; beyond 7 days switch to an absolute date.
    if (days > 7L) return formatAbsoluteDate(epochMs)
    return when {
        minutes < 1L -> "刚刚"
        minutes < 60L -> "${minutes} 分钟前"
        hours < 24L -> "${hours} 小时前"
        else -> "${days} 天前"
    }
}

/** Formats an epoch timestamp as `yyyy-MM-dd` in the device timezone without java.time APIs. */
fun formatAbsoluteDate(epochMs: Long): String {
    val calendar = java.util.Calendar.getInstance().apply { timeInMillis = epochMs }
    val year = calendar.get(java.util.Calendar.YEAR)
    val month = calendar.get(java.util.Calendar.MONTH) + 1
    val day = calendar.get(java.util.Calendar.DAY_OF_MONTH)
    return "%04d-%02d-%02d".format(java.util.Locale.ROOT, year, month, day)
}

fun formatRetryCountdown(retryAtEpochMs: Long?, nowMs: Long = System.currentTimeMillis()): String {
    if (retryAtEpochMs == null || retryAtEpochMs <= nowMs) return "即将重试"
    val remainSeconds = ((retryAtEpochMs - nowMs + 999L) / 1000L).coerceAtLeast(1L)
    return if (remainSeconds < 60L) {
        "${remainSeconds} 秒后重试"
    } else {
        val mins = remainSeconds / 60L
        val secs = remainSeconds % 60L
        if (secs == 0L) "${mins} 分钟后重试" else "${mins} 分 ${secs} 秒后重试"
    }
}

/**
 * Responsive column count for image/local library grids on phone & tablet layouts.
 */
fun computeLibraryGridColumns(widthDp: Int): Int = when {
    widthDp >= 1200 -> 5
    widthDp >= 840 -> 4
    widthDp >= 536 -> 3
    else -> 2
}
