package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus

/** Capture queue keys once, especially when Media3 metadata has to be decoded. */
internal class DownloadQueueEntry<T>(
    val task: T,
    val priority: Int,
    val createdAt: Long,
    val tieBreaker: String? = null,
)

internal fun <T> List<DownloadQueueEntry<T>>.orderedForDownload(): List<T> {
    if (size < 2) return map { it.task }
    val entries = this
    val tieBreak = entries.any { it.tieBreaker != null }
    val native = RustParsers.request(if (tieBreak) 704 else 241, {
        int(entries.size)
        entries.forEach { row ->
            int(row.priority)
            long(row.createdAt)
            if (tieBreak) {
                flag(row.tieBreaker != null)
                row.tieBreaker?.let(::text)
            }
        }
    }) {
        val order = indices(entries.size)
        require(order.size == entries.size)
        val seen = BooleanArray(entries.size)
        order.map { index ->
            require(!seen[index])
            seen[index] = true
            entries[index]
        }
    }
    if (native != null) return native.map { it.task }
    return entries.sortedWith(
        compareByDescending<DownloadQueueEntry<T>> { it.priority }
            .thenBy { it.createdAt }
            .thenBy { it.tieBreaker },
    ).map { it.task }
}

/** Normalize the same page set for enqueue, disk reconciliation, repair and worker execution. */
internal fun Collection<Int>.orderedDownloadPages(): List<Int> {
    if (size < 2) return toList()
    if (!RustParsers.available) return distinct().sorted()
    val pages = if (this is List<Int> && this is RandomAccess) this else toList()
    if ((1 until pages.size).all { pages[it - 1] < pages[it] }) return pages.toList()
    return RustParsers.request(242, {
        int(pages.size)
        pages.forEach(::int)
    }) {
        val result = indices(pages.size).map(pages::get)
        require(result.isNotEmpty() && (1 until result.size).all { result[it - 1] < result[it] })
        result
    } ?: pages.distinct().sorted()
}

private fun RustParsers.Packet.pages(values: List<Int>) {
    int(values.size)
    values.forEach(::int)
}

private fun RustParsers.Frame.projection(maxPages: Long): GalleryScanProjection {
    val status = DownloadStatus.valueOf(text())
    val completed = int()
    val count = int().also { require(it >= 0 && it <= maxPages) }
    val selection = List(count) { int() }
    require((1 until count).all { selection[it - 1] < selection[it] })
    return GalleryScanProjection(status, selection, completed)
}

internal fun DiskSidecarRecord.rustScanProjection(existing: DownloadItem?): GalleryScanProjection? {
    val previous = existing?.selectedPages.orEmpty()
    // Whole-book progress comes from the audit count. Its valid-page list can be very large.
    val needsVerification = declaredSelection.isNotEmpty() || intactSelection.isNotEmpty() || previous.isNotEmpty()
    return RustParsers.request(252, {
        text(status.name)
        text(existing?.status?.name.orEmpty())
        int(totalPages)
        int(completedPages)
        pages(declaredSelection)
        pages(intactSelection)
        pages(previous)
        pages(if (needsVerification) validPages else emptyList())
    }) {
        projection(declaredSelection.size.toLong() + intactSelection.size + previous.size)
    }
}

/** An empty selection means the whole book. Damage outside an explicit selection is ignored. */
internal fun GalleryAudit.repairPlan(selection: List<Int>): GalleryScanProjection {
    if (selection.isEmpty() && isComplete) return GalleryScanProjection(DownloadStatus.COMPLETED, emptyList(), 0)
    val native = RustParsers.request(253, {
        flag(isComplete)
        pages(selection)
        pages(missingPages)
        pages(corruptPages)
        pages(if (selection.isNotEmpty()) validPages else emptyList())
    }) {
        val result = projection(selection.size.toLong() + missingPages.size + corruptPages.size)
        require(result.status == DownloadStatus.QUEUED || result.status == DownloadStatus.COMPLETED)
        if (selection.isNotEmpty()) require(result.selectedPages == selection)
        if (result.status == DownloadStatus.QUEUED) require(result.selectedPages.isNotEmpty())
        result
    }
    if (native != null) return native
    if (selection.isEmpty() && !isComplete) {
        val damaged = (missingPages + corruptPages).orderedDownloadPages()
        if (damaged.isNotEmpty()) return GalleryScanProjection(DownloadStatus.QUEUED, damaged, 0)
    }
    val valid = validPages.toSet()
    val state = if (selection.all { it in valid }) DownloadStatus.COMPLETED else DownloadStatus.QUEUED
    return GalleryScanProjection(state, selection, 0)
}
