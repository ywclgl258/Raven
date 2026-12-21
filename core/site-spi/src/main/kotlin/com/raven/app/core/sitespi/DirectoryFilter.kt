package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DirectoryEntry

/** Match a local directory without sending entry URLs or thumbnails to the parser. */
fun List<DirectoryEntry>.filterDirectory(query: String?, includeId: Boolean = true): List<DirectoryEntry> {
    val term = query?.trim().orEmpty()
    if (isEmpty() || term.isEmpty()) return this
    return nativeDirectoryFilter(term, includeId) ?: filter { row ->
        row.title.contains(term, ignoreCase = true) || (includeId && row.id.contains(term, ignoreCase = true))
    }
}

internal fun List<DirectoryEntry>.nativeDirectoryFilter(term: String, includeId: Boolean): List<DirectoryEntry>? =
    RustParsers.request(47, {
        text(term)
        flag(includeId)
        int(size)
        for (entry in this@nativeDirectoryFilter) {
            text(entry.title)
            if (includeId) text(entry.id)
        }
    }) { indices(size).map(this@nativeDirectoryFilter::get) }
