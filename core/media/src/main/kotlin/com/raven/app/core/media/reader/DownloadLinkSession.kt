package com.raven.app.core.media.reader

import com.raven.app.core.model.GalleryPage
import java.io.File
import kotlinx.serialization.json.Json

/**
 * In-memory accumulator for `links.json` during a multi-page download.
 *
 * The legacy per-page [appendDownloadLink] path re-read, re-encoded, fsynced and renamed the
 * whole index for every page (O(n²) bytes). A session reads the index once when the book starts,
 * records completed pages in memory from every concurrent worker, and [flush] writes the merged
 * index once before commit. Existing links loaded at open time are preserved, so resume keeps
 * already-downloaded pages, and a flush after cancellation still allows a cheap resume.
 */
internal class DownloadLinkSession(
    private val folder: File,
    private val json: Json,
) {
    private val lock = Any()
    private val current = readPageIndex(folder, json)
    private val links = LinkedHashMap<Int, String>(current.links)
    private var dirty = false

    /** Quality written by `prepare` before the session opened; avoids a per-page index re-read. */
    val quality: String? get() = current.downloadQuality

    fun link(index: Int): String? = synchronized(lock) { links[index] }

    fun remember(page: GalleryPage) {
        synchronized(lock) {
            if (links[page.index] != page.pageUrl) {
                links[page.index] = page.pageUrl
                dirty = true
            }
        }
    }

    /** Publishes the accumulated index exactly once; a no-op when nothing changed. */
    fun flush() {
        synchronized(lock) {
            if (!dirty) return
            writePageIndex(
                folder,
                KnownPageLinks(links = links.toMap(), downloadQuality = current.downloadQuality),
                json,
            )
            dirty = false
        }
    }
}
