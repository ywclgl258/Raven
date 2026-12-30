package com.raven.app.feature.library

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem

/** Groups cover the entire library. Counts cover the selected site, even on filtered tabs. */
internal data class DownloadProjection(
    val candidates: List<DownloadItem>,
    val summaries: List<DownloadGroupSummary>,
    val total: Int,
    val active: Int,
    val paused: Int,
    val completed: Int,
    val pinned: Int,
    val attention: Int,
    val failed: Int,
    val storageError: Boolean,
    val completedBytes: Long,
    val cleanableBytes: Long,
)

internal fun DownloadsSources.nativeProjection(
    groups: List<String>,
    activeGroup: String?,
    tags: DownloadTagIndex,
    selected: Set<String>,
    allTags: Boolean,
): DownloadProjection? {
    val positions = groups.withIndex().associate { it.value to it.index }
    return RustParsers.request(707, {
        text(controls.selectedTab.name)
        text(controls.kindFilter.kind?.name.orEmpty())
        text(controls.siteFilter?.value.orEmpty())
        int(positions[activeGroup] ?: -1)
        flag(allTags)
        strings(selected)
        int(groups.size)
        int(downloads.size)
        downloads.forEach { item ->
            text(item.siteId.value)
            text(item.kind.name)
            int(positions[item.groupName.trim()] ?: -1)
            text(item.status.name)
            flag(item.pinnedKeep)
            flag(item.errorCategory == DownloadErrorCategory.STORAGE)
            long(item.totalBytes ?: item.downloadedBytes)
            if (selected.isNotEmpty()) {
                val keys = tags.tagsByItemId[item.id].orEmpty()
                int(keys.size)
                keys.forEach { text(it.key) }
            }
        }
    }) {
        val rows = indices(downloads.size)
        require((1 until rows.size).all { rows[it - 1] < rows[it] })
        val total = int().also { require(it in rows.size..downloads.size) }
        val active = int()
        val paused = int()
        val completed = int()
        val pinned = int()
        val attention = int()
        val failed = int()
        require(active in 0..total && paused in 0..total && completed in 0..total && attention in 0..total)
        require(active + paused + completed + attention == total && pinned in 0..completed && failed in 0..attention)
        val storageError = flag()
        val completedBytes = long()
        val cleanableBytes = long()
        val summaries = groups.map { name ->
            val count = int().also { require(it in 1..downloads.size) }
            DownloadGroupSummary(name, count, int().also { require(it in 0..count) }, long())
        }
        DownloadProjection(
            rows.map(downloads::get), summaries, total, active, paused, completed, pinned,
            attention, failed, storageError, completedBytes, cleanableBytes,
        )
    }
}
