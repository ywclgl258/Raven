package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.CancellationException

internal fun relamanhuaGallerySource(plugin: RelamanhuaSitePlugin): GallerySource = object : GallerySource {
    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val pathWord = plugin.extractPathWord(url)
            ?: throw SiteException.ParseError("无法识别热辣漫画地址：$url", siteId = SiteId.RELAMANHUA)
        val results = plugin.fetchComicDetailResults(pathWord)
        val comic = results.safeObject("comic")
            ?: throw SiteException.ParseError("热辣漫画详情数据为空", siteId = SiteId.RELAMANHUA)
        val name = comic.safeString("name").ifBlank { "Comic $pathWord" }
        val cover = CopyHotApiSupport.stripCoverSize(comic.safeString("cover"))
        val metadata = CopyHotApiSupport.parseComicMetadata(comic)
        val groupsObj = results.safeObject("groups")
        val directChapterUuid = plugin.parseChapterUuid(url)

        val chaptersResult = try {
            Result.success(plugin.loadChapters(pathWord, groupsObj))
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (directChapterUuid == null) throw error
            Result.failure(error)
        }
        val chapters = chaptersResult.getOrDefault(emptyList())
        val target = if (directChapterUuid != null) {
            chapters.firstOrNull { it.uuid == directChapterUuid }
                ?: CopyHotApiSupport.ChapterEntry(directChapterUuid, "章节 $directChapterUuid")
        } else {
            chapters.firstOrNull()
        }
        val chapterWebUrl = target?.let {
            "${plugin.descriptor.baseUrl}/v2h5/comicContent/$pathWord/${it.uuid}"
        }
        val pages = if (target != null) {
            plugin.loadChapterImages(pathWord, target.uuid, forceReload = false).mapIndexed { index, imageUrl ->
                GalleryPage(index = index + 1, pageUrl = "$chapterWebUrl#${index + 1}", imageUrl = imageUrl)
            }
        } else {
            emptyList()
        }
        val itemId = if (directChapterUuid != null) "$pathWord:$directChapterUuid" else pathWord
        val itemUrl = if (directChapterUuid != null) {
            chapterWebUrl ?: "${plugin.descriptor.baseUrl}${RelamanhuaSitePlugin.WEB_COMIC_PREFIX}/$pathWord"
        } else {
            "${plugin.descriptor.baseUrl}${RelamanhuaSitePlugin.WEB_COMIC_PREFIX}/$pathWord"
        }
        val hasMultipleChapters = chapters.size > 1 || (directChapterUuid != null && chaptersResult.isFailure)
        val comments = if (directChapterUuid == null && !metadata.comicUuid.isNullOrBlank()) {
            plugin.fetchComments(metadata.comicUuid)
        } else {
            emptyList()
        }
        return GalleryDetail(
            item = MediaItem(
                siteId = SiteId.RELAMANHUA,
                id = itemId,
                url = itemUrl,
                kind = MediaKind.SERIAL_COMIC,
                title = if (directChapterUuid != null) "$name · ${target?.displayTitle.orEmpty()}" else name,
                coverUrl = cover,
                pageCount = pages.size,
                views = metadata.popular,
                dateLabel = metadata.updatedAt,
                author = metadata.authors.firstOrNull(),
                tags = metadata.tags,
                extra = buildMap {
                    put("comicId", pathWord)
                    put("chapterUuid", target?.uuid.orEmpty())
                    put("chapterName", target?.displayTitle.orEmpty())
                    metadata.statusLabel?.let { put("status", it) }
                    metadata.regionLabel?.let { put("region", it) }
                    metadata.lastChapterName?.let { put("lastChapter", it) }
                },
            ),
            description = metadata.description,
            pageCount = pages.size.coerceAtLeast(1),
            pages = pages,
            tags = metadata.tags,
            authors = metadata.authors,
            categories = metadata.categories,
            comments = comments,
            chaptersUrl = if (hasMultipleChapters) {
                "${plugin.descriptor.baseUrl}${RelamanhuaSitePlugin.WEB_COMIC_PREFIX}/$pathWord#chapters"
            } else {
                null
            },
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex !in 1..detail.pageCount) {
            throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.RELAMANHUA)
        }
        if (!forceReload) {
            detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
        }
        val uuid = detail.item.extra["chapterUuid"].orEmpty().ifBlank {
            detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
                ?.let { ComicUrl.parse(it)?.pathSegments?.lastOrNull() }
                .orEmpty()
        }
        if (uuid.isBlank()) {
            throw SiteException.ParseError("热辣漫画章节信息缺失", siteId = SiteId.RELAMANHUA)
        }
        val pathWord = detail.item.extra["comicId"].orEmpty()
            .ifBlank { plugin.extractPathWord(detail.item.url).orEmpty() }
            .ifBlank { detail.item.id.substringBefore(':') }
        val images = plugin.loadChapterImages(pathWord, uuid, forceReload = forceReload)
        val canonicalChapterUrl = "${plugin.descriptor.baseUrl}/v2h5/comicContent/$pathWord/$uuid"
        return images.getOrNull(pageIndex - 1)?.let { imageUrl ->
            GalleryPage(index = pageIndex, pageUrl = "$canonicalChapterUrl#$pageIndex", imageUrl = imageUrl)
        } ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = SiteId.RELAMANHUA)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val parsed = ComicUrl.parse(pageUrl)
            ?: throw SiteException.ParseError("无法识别热辣漫画图页地址", siteId = SiteId.RELAMANHUA)
        val pathWord = plugin.extractPathWord(pageUrl)
            ?: throw SiteException.ParseError("无法识别热辣漫画作品编号", siteId = SiteId.RELAMANHUA)
        val uuid = plugin.parseChapterUuid(pageUrl)
            ?: throw SiteException.ParseError("无法识别热辣漫画章节编号", siteId = SiteId.RELAMANHUA)
        val pageIndex = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val images = plugin.loadChapterImages(pathWord, uuid, forceReload = forceReload)
        val canonicalChapterUrl = "${plugin.descriptor.baseUrl}/v2h5/comicContent/$pathWord/$uuid"
        return images.getOrNull(pageIndex - 1)?.let { imageUrl ->
            GalleryPage(index = pageIndex, pageUrl = "$canonicalChapterUrl#$pageIndex", imageUrl = imageUrl)
        } ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = SiteId.RELAMANHUA)
    }
}

internal fun relamanhuaLinkResolver(plugin: RelamanhuaSitePlugin): LinkResolver = object : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return plugin.descriptor.matchesHost(parsed.host)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.descriptor.matchesHost(it.host) } ?: return null
        val pathWord = plugin.extractPathWord(parsed.toString()) ?: return null
        val uuid = plugin.parseChapterUuid(parsed.toString())
        return when {
            parsed.fragment.equals("chapters", ignoreCase = true) ->
                "${plugin.descriptor.baseUrl}${RelamanhuaSitePlugin.WEB_COMIC_PREFIX}/$pathWord#chapters"
            uuid != null ->
                "${plugin.descriptor.baseUrl}/v2h5/comicContent/$pathWord/$uuid"
            else ->
                "${plugin.descriptor.baseUrl}${RelamanhuaSitePlugin.WEB_COMIC_PREFIX}/$pathWord"
        }
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.descriptor.matchesHost(it.host) } ?: return null
        val pathWord = plugin.extractPathWord(parsed.toString()) ?: return null
        if (parsed.fragment.equals("chapters", ignoreCase = true)) {
            return ResolvedLink.Feed(
                FeedRequest(
                    siteId = SiteId.RELAMANHUA,
                    section = "chapters",
                    category = pathWord,
                ),
            )
        }
        val uuid = plugin.parseChapterUuid(parsed.toString())
        val canonical = if (uuid != null) {
            "${plugin.descriptor.baseUrl}/v2h5/comicContent/$pathWord/$uuid"
        } else {
            "${plugin.descriptor.baseUrl}${RelamanhuaSitePlugin.WEB_COMIC_PREFIX}/$pathWord"
        }
        val itemId = if (uuid != null) "$pathWord:$uuid" else pathWord
        return ResolvedLink.Gallery(SiteId.RELAMANHUA, itemId, canonical)
    }
}
