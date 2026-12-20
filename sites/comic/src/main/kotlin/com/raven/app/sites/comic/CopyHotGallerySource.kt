package com.raven.app.sites.comic

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * CopyManga 与 Relamanhua 同源协议的差异点：站点标识、错误文案与 URL 模板。
 * 其余解析流程完全一致，因此由 [CopyHotGallerySource] 统一实现。
 */
internal class CopyHotGallerySpec(
    val siteId: SiteId,
    val label: String,
    val descriptor: SiteDescriptor,
    val chapterWebUrl: (pathWord: String, uuid: String) -> String,
    val comicWebUrl: (pathWord: String) -> String,
    val fetchComicDetailResults: suspend (pathWord: String) -> JsonObject,
    val loadChapters: suspend (pathWord: String, groups: JsonObject?) -> List<CopyHotApiSupport.ChapterEntry>,
    val loadChapterImages: suspend (pathWord: String, uuid: String, forceReload: Boolean) -> List<String>,
    val fetchComments: suspend (comicUuid: String) -> WorkCommentPage,
    val extractPathWord: (url: String) -> String?,
    val parseChapterUuid: (url: String) -> String?,
)

/** CopyManga / Relamanhua 共用的图集详情、章节图页与单图解析。 */
internal class CopyHotGallerySource(private val spec: CopyHotGallerySpec) : GallerySource {

    override suspend fun loadGalleryDetail(url: String): GalleryDetail = coroutineScope {
        val pathWord = spec.extractPathWord(url)
            ?: throw SiteException.ParseError("无法识别${spec.label}地址：$url", siteId = spec.siteId)
        val results = spec.fetchComicDetailResults(pathWord)
        val comic = results.safeObject("comic")
            ?: throw SiteException.ParseError("${spec.label}详情数据为空", siteId = spec.siteId)
        val name = comic.safeString("name").ifBlank { "Comic $pathWord" }
        val cover = CopyHotApiSupport.stripCoverSize(comic.safeString("cover"))
        val metadata = CopyHotApiSupport.parseComicMetadata(comic)
        val groupsObj = results.safeObject("groups")
        val directChapterUuid = spec.parseChapterUuid(url)

        val commentsDeferred = if (directChapterUuid == null && !metadata.comicUuid.isNullOrBlank()) {
            async {
                suspendRunCatching { spec.fetchComments(metadata.comicUuid).comments }
                    .onFailure { RavenLog.w("Gallery", "加载作品评论预览失败：" + it.javaClass.simpleName) }
                    .getOrDefault(emptyList())
            }
        } else {
            null
        }
        val directImagesDeferred = if (directChapterUuid != null && spec.siteId != SiteId.RELAMANHUA) {
            async { spec.loadChapterImages(pathWord, directChapterUuid, false) }
        } else {
            null
        }

        val chaptersResult = suspendRunCatching { spec.loadChapters(pathWord, groupsObj) }
        val chapters = chaptersResult.getOrElse { error ->
            if (directChapterUuid == null) throw error
            RavenLog.w("Gallery", "Chapter list unavailable (${error.javaClass.simpleName})")
            emptyList()
        }
        val target = resolveChapter(chapters, directChapterUuid)
        val chapterWebUrl = target?.let { spec.chapterWebUrl(pathWord, it.uuid) }
        // A denied chapter can still contain preview images. Keep its directory but discard the preview.
        val images = try {
            if (spec.siteId == SiteId.RELAMANHUA && target?.locked == true) throw RelaRestrictedChapter()
            if (directImagesDeferred != null) {
                directImagesDeferred.await()
            } else {
                target?.let { spec.loadChapterImages(pathWord, it.uuid, false) }.orEmpty()
            }
        } catch (restricted: RelaRestrictedChapter) {
            // 受限章节保留预告目录，仅丢弃预览图；下方 images == null 会派生出受限标记。
            RavenLog.w("Gallery", "${spec.label} 保留章节目录并跳过预览图：" + restricted.message)
            null
        }
        val pages = images.orEmpty().mapIndexed { index, imageUrl ->
            GalleryPage(index = index + 1, pageUrl = "$chapterWebUrl#${index + 1}", imageUrl = imageUrl)
        }
        val itemId = if (directChapterUuid != null) "$pathWord:$directChapterUuid" else pathWord
        val itemUrl = if (directChapterUuid != null) {
            chapterWebUrl ?: spec.comicWebUrl(pathWord)
        } else {
            spec.comicWebUrl(pathWord)
        }
        val hasMultipleChapters = chapters.size > 1 || (directChapterUuid != null && chaptersResult.isFailure)
        val comments = commentsDeferred?.await().orEmpty()
        GalleryDetail(
            item = MediaItem(
                siteId = spec.siteId,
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
                    if (spec.siteId == SiteId.RELAMANHUA) {
                        if (images == null) markRestrictedChapter()
                        else put("accessLabel", if (pages.isNotEmpty()) "本章可读" else RELA_ACCESS_UNKNOWN)
                    }
                    put("comicId", pathWord)
                    put("chapterUuid", target?.uuid.orEmpty())
                    chapterWebUrl?.let { put("chapterUrl", it) }
                    put("chapterName", target?.displayTitle.orEmpty())
                    metadata.statusLabel?.let { put("status", it) }
                    metadata.regionLabel?.let { put("region", it) }
                    metadata.lastChapterName?.let { put("lastChapter", it) }
                },
            ),
            description = metadata.description,
            pageCount = if (spec.siteId == SiteId.RELAMANHUA) pages.size else pages.size.coerceAtLeast(1),
            pages = pages,
            tags = metadata.tags,
            authors = metadata.authors,
            categories = metadata.categories,
            comments = comments,
            chaptersUrl = if (hasMultipleChapters) "${spec.comicWebUrl(pathWord)}#chapters" else null,
        )
    }

    private fun resolveChapter(
        chapters: List<CopyHotApiSupport.ChapterEntry>,
        directUuid: String?,
    ): CopyHotApiSupport.ChapterEntry? {
        if (directUuid == null) return chapters.firstOrNull()
        return chapters.firstOrNull { it.uuid == directUuid }
            ?: CopyHotApiSupport.ChapterEntry(directUuid, "章节 $directUuid")
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex !in 1..detail.pageCount) {
            throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = spec.siteId)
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
            throw SiteException.ParseError("${spec.label}章节信息缺失", siteId = spec.siteId)
        }
        val pathWord = detail.item.extra["comicId"].orEmpty()
            .ifBlank { spec.extractPathWord(detail.item.url).orEmpty() }
            .ifBlank { detail.item.id.substringBefore(':') }
        val images = spec.loadChapterImages(pathWord, uuid, forceReload)
        val canonicalChapterUrl = spec.chapterWebUrl(pathWord, uuid)
        return images.getOrNull(pageIndex - 1)?.let { imageUrl ->
            GalleryPage(index = pageIndex, pageUrl = "$canonicalChapterUrl#$pageIndex", imageUrl = imageUrl)
        } ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = spec.siteId)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val parsed = ComicUrl.parse(pageUrl)
            ?: throw SiteException.ParseError("无法识别${spec.label}图页地址", siteId = spec.siteId)
        val pathWord = spec.extractPathWord(pageUrl)
            ?: throw SiteException.ParseError("无法识别${spec.label}作品编号", siteId = spec.siteId)
        val uuid = spec.parseChapterUuid(pageUrl)
            ?: throw SiteException.ParseError("无法识别${spec.label}章节编号", siteId = spec.siteId)
        val pageIndex = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val images = spec.loadChapterImages(pathWord, uuid, forceReload)
        val canonicalChapterUrl = spec.chapterWebUrl(pathWord, uuid)
        return images.getOrNull(pageIndex - 1)?.let { imageUrl ->
            GalleryPage(index = pageIndex, pageUrl = "$canonicalChapterUrl#$pageIndex", imageUrl = imageUrl)
        } ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = spec.siteId)
    }
}
