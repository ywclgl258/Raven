package com.raven.app.core.sitespi

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId

/** Authoritative album declarations only, never counts inferred from the fetched detail. */
class GalleryImageCounts(private val site: SiteId) {
    private val recent = LruCache<String, Int>(128)
    private var read: suspend (String) -> Int? = { recent.get(it) }
    private var write: suspend (Map<String, Int>) -> Unit = { values -> values.forEach { (key, n) -> recent.put(key, n) } }

    /** Installed once, on the host before registration. Worker instances have no disk access. */
    fun attach(load: suspend (String) -> Int?, save: suspend (Map<String, Int>) -> Unit) {
        read = load
        write = save
    }

    suspend fun remember(items: List<MediaItem>) {
        val counts = items.filter { it.siteId == site && it.kind == MediaKind.PHOTO && it.id.isNotBlank() }
            .mapNotNull { item -> item.pageCount?.takeIf { it > 0 }?.let { item.id to it } }.toMap()
        if (counts.isNotEmpty()) write(counts)
    }

    suspend fun expected(id: String): Int? = read(id)

    suspend fun check(id: String, detail: GalleryDetail): Boolean {
        val pages = detail.pages
        val count = expected(id)
        if (detail.item.siteId != site || detail.item.id != id || pages.isEmpty() ||
            detail.pageCount != pages.size || pages.withIndex().any { (i, p) -> p.index != i + 1 || p.imageUrl.isBlank() } ||
            pages.distinctBy { it.imageUrl }.size != pages.size
        ) throw SiteException.ParseError("图集页面缺失或重复，请重新加载", site)
        if (count == null) return false
        if (count != pages.size) throw SiteException.ParseError("图集张数不符（${pages.size}/$count），请重新加载", site)
        return true
    }
}
