package com.raven.app.sites.gallery

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.util.WeakHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class AlbumIndexes(private val id: SiteId) {
    // A live detail keeps its validated blocks even when other albums are opened.
    private val indexedAlbums = WeakHashMap<MediaItem, AlbumIndex>()

    @Synchronized
    fun indexFor(detail: GalleryDetail): AlbumIndex? {
        val item = detail.item
        val size = item.extra["albumBlockSize"]?.toIntOrNull()?.takeIf { it in 1..detail.pages.size } ?: return null
        val initial = detail.pages.take(size).map { it.imageUrl }
        return indexedAlbums[item]?.takeIf { it.get(item.url) == initial } ?: AlbumIndex(detail.pages).also {
            it.put(item.url, initial)
            indexedAlbums[item] = it
        }
    }

    @Synchronized
    fun activeIndex(canonical: String): AlbumIndex? =
        indexedAlbums.entries.firstOrNull { it.key.url == canonical }?.value

    // Sparse page addresses must keep their original offsets. Never cache a short or repeated block.
    inner class AlbumIndex(pages: List<GalleryPage>) {
        private val sizes = pages.groupingBy { it.pageUrl.substringBefore('#') }.eachCount()
        private val loaded = mutableMapOf<String, List<String>>()
        private val locks = sizes.keys.associateWith { Mutex() }

        suspend fun images(url: String, reload: Boolean, load: suspend () -> List<String>): List<String> {
            val lock = locks[url] ?: throw SiteException.ParseError("图集分页地址已变化，请刷新图集", id)
            return lock.withLock {
                if (!reload) get(url)?.let { return@withLock it }
                val block = load()
                currentCoroutineContext().ensureActive()
                put(url, block)
                block
            }
        }

        @Synchronized
        fun get(url: String) = loaded[url]

        @Synchronized
        fun put(url: String, block: List<String>) {
            if (sizes[url] != block.size) throw SiteException.ParseError("图集未加载完整，请重试当前分段", id)
            val candidates = block.toSet()
            if (loaded.any { (other, images) -> other != url && images.any(candidates::contains) }) {
                throw SiteException.ParseError("图集分页返回了重复内容，请重试当前分段", id)
            }
            loaded[url] = block
        }
    }
}
