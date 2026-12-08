package com.raven.app.core.media.download

import com.raven.app.core.model.DownloadErrorCategory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Anonymous in-memory download failure ledger for the diagnostics snapshot.
 *
 * Only the [DownloadErrorCategory] enum name and a count are retained. Exception messages, URLs,
 * request headers, and credentials never enter this ledger, so it is safe to include in the
 * feedback diagnostic bundle.
 */
object DownloadFailureLedger {
    private val counts = ConcurrentHashMap<DownloadErrorCategory, AtomicLong>()

    fun record(category: DownloadErrorCategory) {
        counts.computeIfAbsent(category) { AtomicLong() }.incrementAndGet()
    }

    fun summary(): String? {
        if (counts.isEmpty()) return null
        return counts.entries
            .sortedByDescending { it.value.get() }
            .joinToString("\n") { (category, count) -> "${category.name} × ${count.get()}" }
    }

    fun clear() = counts.clear()
}
