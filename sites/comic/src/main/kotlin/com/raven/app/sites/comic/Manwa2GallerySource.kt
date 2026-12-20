package com.raven.app.sites.comic

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

internal fun manwa2GallerySource(plugin: Manwa2SitePlugin): GallerySource = object : GallerySource {
    override suspend fun loadGalleryDetail(url: String): GalleryDetail = coroutineScope {
        plugin.parseChapterIds(url)?.let { (comicId, chapterId) ->
            return@coroutineScope plugin.loadChapterDetail(comicId, chapterId, url)
        }
        val comicId = plugin.extractComicId(url)
            ?: throw SiteException.ParseError("无法识别漫蛙2作品地址：$url", siteId = SiteId.MANWA2)
        val detailDeferred = async { plugin.fetchComicDetail(comicId) }
        val chaptersDeferred = async { plugin.fetchChapters(comicId) }
        val meta = plugin.parser.parseComicMeta(detailDeferred.await(), comicId)
        val chapters = chaptersDeferred.await()
        val first = chapters.firstOrNull()
        val cdnIdx = plugin.parseCdnIndex(url)
        val pages = if (first != null) {
            plugin.loadChapterImages(first.id, forceReload = false).mapIndexed { index, rawImg ->
                GalleryPage(
                    index = index + 1,
                    pageUrl = plugin.pageAddress(comicId, first.id, index + 1, cdnIdx),
                    imageUrl = plugin.rewriteImageHost(rawImg, cdnIdx),
                )
            }
        } else {
            emptyList()
        }
        GalleryDetail(
            item = MediaItem(
                siteId = SiteId.MANWA2,
                id = comicId,
                url = "${plugin.descriptor.baseUrl}/comic/$comicId",
                kind = MediaKind.SERIAL_COMIC,
                title = meta.title,
                coverUrl = meta.coverUrl,
                pageCount = pages.size,
                views = meta.views,
                likes = meta.likes,
                dateLabel = meta.dateLabel,
                author = meta.authors.firstOrNull(),
                tags = meta.tags,
                extra = buildMap {
                    put("comicId", comicId)
                    put("chapterId", first?.id.orEmpty())
                    put("chapterName", first?.title.orEmpty())
                    meta.statusLabel?.let { put("status", it) }
                },
            ),
            description = meta.description,
            pageCount = pages.size.coerceAtLeast(1),
            pages = pages,
            tags = meta.tags,
            authors = meta.authors,
            categories = meta.categories,
            related = meta.related,
            chaptersUrl = if (chapters.size > 1) "${plugin.descriptor.baseUrl}/comic/$comicId#chapters" else null,
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex !in 1..detail.pageCount) {
            throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.MANWA2)
        }
        val page = detail.pages.firstOrNull { it.index == pageIndex }
        if (!forceReload && page != null && page.imageUrl.isNotBlank()) return page
        val cdnIdx = plugin.parseCdnIndex(page?.pageUrl ?: detail.item.url)
        val comicId = detail.item.extra["comicId"].orEmpty()
            .ifBlank { plugin.extractComicId(detail.item.url).orEmpty() }
            .ifBlank { detail.item.id.substringBefore(':') }
        val chapterId = detail.item.extra["chapterId"].orEmpty().ifBlank {
            page?.pageUrl?.let { plugin.parseChapterIds(it)?.second }.orEmpty()
        }
        if (comicId.isBlank() || chapterId.isBlank()) {
            throw SiteException.ParseError("漫蛙2章节信息缺失", siteId = SiteId.MANWA2)
        }
        val images = plugin.loadChapterImages(chapterId, forceReload = forceReload)
        val rawImg = images.getOrNull(pageIndex - 1)
            ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = SiteId.MANWA2)
        return GalleryPage(
            index = pageIndex,
            pageUrl = plugin.pageAddress(comicId, chapterId, pageIndex, cdnIdx),
            imageUrl = plugin.rewriteImageHost(rawImg, cdnIdx),
        )
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val parsed = ComicUrl.parse(pageUrl)
            ?: throw SiteException.ParseError("无法识别漫蛙2图页地址", siteId = SiteId.MANWA2)
        val (comicId, chapterId) = plugin.parseChapterIds(pageUrl)
            ?: throw SiteException.ParseError("无法识别漫蛙2章节编号", siteId = SiteId.MANWA2)
        val pageIndex = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val cdnIdx = plugin.parseCdnIndex(pageUrl)
        if (forceReload || cdnIdx > 0) {
            plugin.refreshAesKeyIfNeeded()
        }
        val images = plugin.loadChapterImages(chapterId, forceReload = forceReload)
        val rawImg = images.getOrNull(pageIndex - 1)
            ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = SiteId.MANWA2)
        return GalleryPage(
            index = pageIndex,
            pageUrl = plugin.pageAddress(comicId, chapterId, pageIndex, cdnIdx),
            imageUrl = plugin.rewriteImageHost(rawImg, cdnIdx),
        )
    }

    override fun reloadUrlOnError(cause: SiteException, page: GalleryPage): String? {
        if (cause is SiteException.NotFound || cause is SiteException.AuthRequired) return null
        if (cause is SiteException.Forbidden && cause.isChallenge) return null
        val parsed = ComicUrl.parse(page.pageUrl) ?: return null
        val currentCdn = parsed.queryParameter("cdn")?.toIntOrNull() ?: 0
        val nextCdn = currentCdn + 1
        if (nextCdn >= Manwa2SitePlugin.CDN_HOSTS.size) return null
        return parsed.setQueryParameter("cdn", nextCdn.toString()).toString()
    }
}
