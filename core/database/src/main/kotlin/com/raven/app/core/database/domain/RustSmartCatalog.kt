package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle
import java.nio.BufferOverflowException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

private const val MAX_FRAME = 16 shl 20
private const val SAVED_BYTES = 24
private const val DOWNLOAD_BYTES = 36
private const val PROGRESS_BYTES = 48
private const val CATALOG_OPERATION = 96
private const val RESULT_ROW_BYTES = 44
private const val SAVED = 0
private const val WATCH = 1
private const val READING = 2
private const val DOWNLOAD = 3

private class Fields(
    val site: SiteId,
    val media: String,
    val kind: MediaKind,
    val title: String,
    val url: String,
    val cover: String,
    val status: DownloadStatus?,
)

private class CatalogFrame(total: Int) {
    private var previousSite = ""
    private var siteKey = ByteArray(0)
    // One contiguous frame avoids per-field stream locks on ART.
    private var data = ByteBuffer.allocate(minOf(MAX_FRAME, 4 + total * 64)).putInt(1)
    val rows = ArrayList<Fields>(total)

    fun frame(): ByteArray = data.array().copyOf(data.position())

    private fun key(value: String): ByteArray =
        if (value.any { it.isSurrogate() }) value.encodeToByteArray(throwOnInvalidSequence = true)
        else value.encodeToByteArray()

    fun row(
        source: Int,
        site: SiteId,
        media: String,
        kind: MediaKind,
        title: String,
        url: String,
        cover: String,
        stamp: Long,
        status: DownloadStatus? = null,
    ) {
        if (site.value.length > MAX_FRAME || media.length > MAX_FRAME) throw BufferOverflowException()
        if (site.value != previousSite) {
            siteKey = key(site.value)
            previousSite = site.value
        }
        val workKey = key(media)
        val fixedSize = when (source) {
            SAVED -> SAVED_BYTES
            DOWNLOAD -> DOWNLOAD_BYTES
            else -> PROGRESS_BYTES
        }
        val needed = data.position() + siteKey.size + workKey.size + fixedSize
        if (needed > data.capacity()) {
            if (needed > MAX_FRAME) throw BufferOverflowException()
            val larger = ByteBuffer.allocate(maxOf(needed, data.capacity() * 2).coerceAtMost(MAX_FRAME))
            data.flip()
            larger.put(data)
            data = larger
        }
        var fields = 0
        if (title.isNotBlank()) fields = fields or 1
        if (url.isNotBlank()) fields = fields or 2
        if (cover.isNotBlank()) fields = fields or 4
        data.putInt(source).putInt(siteKey.size).put(siteKey).putInt(workKey.size).put(workKey)
        data.putInt(fields).putLong(stamp)
        rows.add(Fields(site, media, kind, title, url, cover, status))
    }

    fun long(value: Long) {
        data.putLong(value)
    }

    fun flag(value: Boolean) {
        data.putInt(if (value) 1 else 0)
    }
}

/** Reading rows have already been grouped by operation 83. Descriptive fields and tags stay on the JVM. */
internal fun rustCatalog(
    watches: List<WatchProgress>,
    works: List<ReadingProgress>,
    favorites: List<FavoriteItem>,
    shelfItems: List<ShelfItem>,
    downloads: List<DownloadItem>,
    cachedTags: Map<String, List<TagRef>>,
): List<SmartShelfEntry>? {
    if (!RustParsers.available) return null
    val total = watches.size.toLong() + works.size + favorites.size + shelfItems.size + downloads.size
    if (total == 0L) return emptyList()
    if (total > MAX_FRAME / SAVED_BYTES) return null
    val input = CatalogFrame(total.toInt())
    try {
        for (s in shelfItems) {
            input.row(SAVED, s.siteId, s.mediaId, s.kind, s.title, s.url, s.coverUrl, s.addedAt)
        }
        for (f in favorites) {
            val kind = f.kind.toMediaKindOrNull() ?: continue
            input.row(SAVED, f.siteId, f.targetId, kind, f.title, f.url, f.coverUrl, f.addedAt)
        }
        for (w in watches) {
            val kind = CompletionPolicy.watchKind(w)
            input.row(WATCH, w.siteId, w.mediaId, kind, w.title, w.url, w.coverUrl, w.updatedAt)
            input.long(w.positionMs)
            input.long(w.durationMs)
            input.flag(w.completed)
            input.flag(kind == MediaKind.AUDIO)
        }
        for (r in works) {
            input.row(READING, r.siteId, r.workId, r.kind, r.workTitle, r.seriesUrl ?: r.url, r.coverUrl, r.updatedAt)
            input.long(r.currentPage.toLong())
            input.long(r.totalPages.toLong())
            input.flag(r.completed)
            input.flag(r.seriesId != null)
        }
        for (d in downloads) {
            input.row(DOWNLOAD, d.siteId, d.mediaId, d.kind.toMediaKind(), d.title, d.url, d.coverUrl, d.createdAt, d.status)
            input.long(d.updatedAt)
            input.flag(d.status == DownloadStatus.COMPLETED)
        }
    } catch (_: BufferOverflowException) {
        RavenLog.d("SmartCatalog", "Catalog exceeds native frame size")
        return null
    } catch (_: CharacterCodingException) {
        RavenLog.d("SmartCatalog", "Invalid Unicode in catalog key")
        return null
    }
    val rows = input.rows
    return RustParsers.binary(CATALOG_OPERATION, input.frame()) {
        val count = count(RESULT_ROW_BYTES)
        require(count <= rows.size && (count == 0) == rows.isEmpty())
        val seen = BooleanArray(rows.size)
        List(count) {
            val index = int()
            require(index in rows.indices && !seen[index])
            seen[index] = true
            val base = rows[index]
            fun source(i: Int): Fields {
                require(i in rows.indices)
                return rows[i].also { require(it.site == base.site && it.media == base.media) }
            }
            val title = source(int()).title
            val url = source(int()).url
            val cover = source(int()).cover
            val download = int()
            val status = if (download == -1) null else requireNotNull(source(download).status)
            catalogEntry(base.site, base.media, base.kind, title, url, cover, status) {
                cachedTags["${base.site.value}:${base.media}"].orEmpty()
            }
        }
    }
}

internal inline fun RustParsers.Frame.catalogEntry(
    site: SiteId,
    media: String,
    kind: MediaKind,
    title: String,
    url: String,
    cover: String,
    status: DownloadStatus?,
    tags: () -> List<TagRef>,
): SmartShelfEntry {
    val updated = long()
    val added = long()
    val bits = int()
    val fraction = if (bits == -1) null else Float.fromBits(bits).also { require(it in 0f..1f) }
    val flags = int().also { require(it in 0..7) }
    return SmartShelfEntry(
        siteId = site,
        mediaId = media,
        kind = kind,
        title = title,
        url = url,
        coverUrl = cover,
        lastActivityAt = updated,
        addedAt = added,
        progressFraction = fraction,
        started = flags and 1 != 0,
        completed = flags and 2 != 0,
        isOffline = flags and 4 != 0,
        downloadStatus = status,
        tags = tags(),
    )
}
