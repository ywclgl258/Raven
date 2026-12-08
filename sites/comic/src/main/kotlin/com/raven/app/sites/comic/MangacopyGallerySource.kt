package com.raven.app.sites.comic

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import kotlinx.coroutines.CancellationException

/** Gallery detail and page resolution for the CopyManga plugin. */
internal class MangacopyGallerySource(
    private val descriptor: SiteDescriptor,
    private val catalog: CopyCatalogSource,
    private val loadChapterImages: suspend (pathWord: String, uuid: String, forceReload: Boolean) -> List<String>,
    private val extractPathWord: (String) -> String?,
    private val parseChapterUuid: (String) -> String?,
) : GallerySource {

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val pathWord = extractPathWord(url)
            ?: throw SiteException.ParseError("无法识别拷贝漫画地址：$url", siteId = SiteId.MANGACOPY)
        val results = catalog.fetchComicDetailResults(pathWord)
        val comic = results.safeObject("comic")
            ?: throw SiteException.ParseError("拷贝漫画详情数据为空", siteId = SiteId.MANGACOPY)
        val name = comic.safeString("name").ifBlank { "Comic $pathWord" }
        val cover = CopyHotApiSupport.stripCoverSize(comic.safeString("cover"))
        val metadata = CopyHotApiSupport.parseComicMetadata(comic)
        val groupsObj = results.safeObject("groups")
        val directChapterUuid = parseChapterUuid(url)

        val chaptersResult = try {
            Result.success(catalog.loadChapters(pathWord, groupsObj))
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
        val chapterWebUrl = target?.let { "${descriptor.baseUrl}/comic/$pathWord/chapter/${it.uuid}" }
        val pages = if (target != null) {
            loadChapterImages(pathWord, target.uuid, false).mapIndexed { index, imageUrl ->
                GalleryPage(index = index + 1, pageUrl = "$chapterWebUrl#${index + 1}", imageUrl = imageUrl)
            }
        } else {
            emptyList()
        }
        val itemId = if (directChapterUuid != null) "$pathWord:$directChapterUuid" else pathWord
        val itemUrl = if (directChapterUuid != null) {
            chapterWebUrl ?: "${descriptor.baseUrl}/comic/$pathWord"
        } else {
            "${descriptor.baseUrl}/comic/$pathWord"
        }
        val hasMultipleChapters = chapters.size > 1 || (directChapterUuid != null && chaptersResult.isFailure)
        val comments = if (directChapterUuid == null && !metadata.comicUuid.isNullOrBlank()) {
            catalog.fetchComments(metadata.comicUuid)
        } else {
            emptyList()
        }
        return GalleryDetail(
            item = MediaItem(
                siteId = SiteId.MANGACOPY,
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
            chaptersUrl = if (hasMultipleChapters) "${descriptor.baseUrl}/comic/$pathWord#chapters" else null,
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex !in 1..detail.pageCount) {
            throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.MANGACOPY)
        }
        if (!forceReload) {
            detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
        }
        val uuid = detail.item.extra["chapterUuid"].orEmpty().ifBlank {
            // 阅读器可能从数据库/路由重建详情而丢失 extra，此时从 pageUrl 反推章节 uuid。
            detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
                ?.let { ComicUrl.parse(it)?.pathSegments?.lastOrNull() }
                .orEmpty()
        }
        if (uuid.isBlank()) {
            throw SiteException.ParseError("拷贝漫画章节信息缺失", siteId = SiteId.MANGACOPY)
        }
        val pathWord = detail.item.extra["comicId"].orEmpty()
            .ifBlank { extractPathWord(detail.item.url).orEmpty() }
            .ifBlank { detail.item.id.substringBefore(':') }
        val images = loadChapterImages(pathWord, uuid, forceReload)
        val canonicalChapterUrl = "${descriptor.baseUrl}/comic/$pathWord/chapter/$uuid"
        return images.getOrNull(pageIndex - 1)?.let { imageUrl ->
            GalleryPage(index = pageIndex, pageUrl = "$canonicalChapterUrl#$pageIndex", imageUrl = imageUrl)
        } ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = SiteId.MANGACOPY)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val parsed = ComicUrl.parse(pageUrl)
            ?: throw SiteException.ParseError("无法识别拷贝漫画图页地址", siteId = SiteId.MANGACOPY)
        val pathWord = extractPathWord(pageUrl)
            ?: throw SiteException.ParseError("无法识别拷贝漫画作品编号", siteId = SiteId.MANGACOPY)
        val uuid = parseChapterUuid(pageUrl)
            ?: throw SiteException.ParseError("无法识别拷贝漫画章节编号", siteId = SiteId.MANGACOPY)
        val pageIndex = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val images = loadChapterImages(pathWord, uuid, forceReload)
        val canonicalChapterUrl = "${descriptor.baseUrl}/comic/$pathWord/chapter/$uuid"
        return images.getOrNull(pageIndex - 1)?.let { imageUrl ->
            GalleryPage(index = pageIndex, pageUrl = "$canonicalChapterUrl#$pageIndex", imageUrl = imageUrl)
        } ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = SiteId.MANGACOPY)
    }
}
