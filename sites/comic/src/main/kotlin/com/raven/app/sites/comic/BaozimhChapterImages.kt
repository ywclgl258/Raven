package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRequestKind

internal suspend fun BaozimhSitePlugin.loadChapterPages(
    comicId: String,
    slot: String,
    cdnIdx: Int,
    forceReload: Boolean = false,
): List<GalleryPage> {
    val key = "$comicId:$slot"
    val pages = chapterImageCache.getOrPutSuspend(key, forceReload) {
        withChapterMirror(comicId, slot) { url, host ->
            fetchAllChapterSubPages(url, host, comicId, slot)
        }
    }
    if (cdnIdx == 0) return pages
    return pages.map { page ->
        page.copy(
            pageUrl = ComicUrl.parse(page.pageUrl)?.setQueryParameter("cdn", cdnIdx.toString())?.toString() ?: page.pageUrl,
            imageUrl = applyImageCdn(page.imageUrl, cdnIdx),
        )
    }
}

internal suspend fun BaozimhSitePlugin.resolveChapterPage(pageUrl: String, forceReload: Boolean): GalleryPage {
    val parsed = ComicUrl.parse(pageUrl)?.takeIf { matchesContentHost(it.host) && it.isHttps }
        ?: throw SiteException.ParseError("无法识别包子漫畫图页地址", siteId = SiteId.BAOZIMH)
    val (comicId, slot) = parseChapterIdentity(pageUrl)
        ?: throw SiteException.ParseError("无法识别包子漫畫章节编号", siteId = SiteId.BAOZIMH)
    val index = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: 1
    val cdn = parseCdnIndex(pageUrl)
    val offset = parsed.queryParameter("offset")?.toIntOrNull()
    val file = parsed.encodedPath.substringAfterLast('/').removeSuffix(".html")
    if (offset == null || offset !in 0 until index || !file.isSubpageOf(slot)) {
        val pages = loadChapterPages(comicId, slot, cdn, forceReload)
        return pages.getOrNull(index - 1)
            ?: throw SiteException.NotFound("页码超出范围：$index / ${pages.size}", siteId = SiteId.BAOZIMH)
    }
    // The local offset includes a repeated seam image even though the continuous index skips it.
    val image = withChapterMirror(comicId, file) { url, host ->
        val body = executeTextChecked(url, host, SiteRequestKind.PAGE)
        parser.parseChapterPage(body, url).images.getOrNull(offset) ?: throw IncompleteChapter("子页图片缺失")
    }
    return GalleryPage(index = index, pageUrl = pageUrl, imageUrl = applyImageCdn(image, cdn))
}

private suspend fun <T> BaozimhSitePlugin.withChapterMirror(
    comicId: String,
    file: String,
    read: suspend (url: String, host: String) -> T,
): T {
    val mirrors = mirrorRouter.candidateHosts()
    val activeHost = mirrorRouter.activeHost(httpClient.currentRouteKey(mirrors.map { "https://$it" }))
    val candidates = (listOf(activeHost) + BaozimhSitePlugin.CHAPTER_FALLBACK_HOSTS + mirrors)
        .filter(String::isNotBlank).distinct()
    var failure: SiteException? = null
    for (host in candidates) {
        val prefix = if (host.startsWith("app")) "/baozimhapp" else ""
        try {
            return read("https://$host$prefix/comic/chapter/$comicId/$file.html", host)
        } catch (error: SiteException) {
            if (failure !is IncompleteChapter) failure = error
        }
    }
    throw failure ?: SiteException.Network("包子漫畫暂无可用节点", siteId = SiteId.BAOZIMH)
}

private class IncompleteChapter(reason: String) :
    SiteException.ParseError("包子漫畫章节不完整，$reason，请重试", siteId = SiteId.BAOZIMH)

private fun String.isSubpageOf(slot: String): Boolean =
    startsWith("${slot}_") && removePrefix("${slot}_").toIntOrNull()?.let { it >= 2 } == true

private suspend fun BaozimhSitePlugin.fetchAllChapterSubPages(
    firstUrl: String,
    host: String,
    comicId: String,
    slot: String,
): List<GalleryPage> {
    val parts = mutableListOf<BaoziChapterPart>()
    val visited = hashSetOf<String>()
    var currentUrl = firstUrl
    repeat(BaozimhSitePlugin.MAX_SUB_PAGES) {
        val file = currentUrl.substringBefore('?').substringBefore('#').substringAfterLast('/').removeSuffix(".html")
        if (!visited.add(file)) throw IncompleteChapter("分页出现循环")
        val body = executeTextChecked(currentUrl, host, SiteRequestKind.PAGE)
        val (images, nextHref) = parser.parseChapterPage(body, currentUrl)
        if (images.isEmpty()) throw IncompleteChapter("第 ${visited.size} 段图片缺失")
        parts.add(BaoziChapterPart(file, images))
        if (nextHref == null) {
            val root = "${descriptor.baseUrl}/comic/chapter/$comicId"
            return nativeChapterPages(root, slot, parts) ?: buildList {
                val seen = hashSetOf<String>()
                parts.forEach { part ->
                    part.images.forEachIndexed { offset, url ->
                        if (seen.add(url)) add(part.page(root, slot, offset, size + 1))
                    }
                }
            }
        }
        val resolved = ComicUrl.parse(currentUrl)?.resolve(nextHref)
        val nextFile = resolved?.encodedPath?.substringAfterLast('/')?.removeSuffix(".html")
        if (resolved == null || !resolved.isHttps || !matchesContentHost(resolved.host) ||
            !resolved.encodedPath.endsWith("/comic/chapter/$comicId/$nextFile.html") ||
            nextFile == null || (nextFile != slot && !nextFile.isSubpageOf(slot))
        ) throw IncompleteChapter("下一页地址无效")
        currentUrl = resolved.toString()
    }
    throw IncompleteChapter("已达到 ${BaozimhSitePlugin.MAX_SUB_PAGES} 段上限")
}

internal data class BaoziChapterPart(val file: String, val images: List<String>) {
    fun page(root: String, slot: String, offset: Int, index: Int): GalleryPage {
        val suffix = if (file == slot) "" else "?offset=$offset"
        return GalleryPage(index = index, pageUrl = "$root/$file.html$suffix#$index", imageUrl = images[offset])
    }
}

internal fun nativeChapterPages(
    root: String,
    slot: String,
    parts: List<BaoziChapterPart>,
): List<GalleryPage>? = RustParsers.request(327, {
    int(parts.size)
    parts.forEach { strings(it.images) }
}) {
    val size = count(2 * Int.SIZE_BYTES)
    require(size in 1..parts.sumOf { it.images.size })
    List(size) { index ->
        val part = parts[int().also { require(it in parts.indices) }]
        val offset = int().also { require(it in part.images.indices) }
        part.page(root, slot, offset, index + 1)
    }
}
