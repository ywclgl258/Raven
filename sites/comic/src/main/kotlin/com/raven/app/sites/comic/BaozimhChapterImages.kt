package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import org.jsoup.Jsoup

internal suspend fun BaozimhSitePlugin.loadChapterImages(
    comicId: String,
    slot: String,
    forceReload: Boolean,
): List<String> {
    if (comicId.isBlank() || slot.isBlank()) return emptyList()
    val cacheKey = "$comicId:$slot"
    if (!forceReload) {
        chapterImageCache.get(cacheKey)?.let { return it }
    }

    val mirrors = mirrorRouter.candidateHosts()
    val activeHost = mirrorRouter.activeHost(httpClient.currentRouteKey(mirrors.map { "https://$it" }))
    val candidateHosts = buildList {
        if (activeHost.isNotBlank()) add(activeHost)
        BaozimhSitePlugin.CHAPTER_FALLBACK_HOSTS.forEach { if (it !in this) add(it) }
        mirrors.forEach { if (it !in this) add(it) }
    }

    var lastError: Throwable? = null
    for (host in candidateHosts) {
        val isAppMirror = host.startsWith("app")
        val prefix = if (isAppMirror) "/baozimhapp" else ""
        val firstUrl = "https://$host$prefix/comic/chapter/$comicId/$slot.html"
        try {
            val pages = fetchAllChapterSubPages(firstUrl, host, comicId, slot)
            if (pages.isNotEmpty()) {
                chapterImageCache.put(cacheKey, pages)
                return pages
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            lastError = error
        }
    }
    throw (lastError as? SiteException)
        ?: SiteException.ParseError("包子漫畫章节暂无可用图片", siteId = SiteId.BAOZIMH)
}

internal suspend fun BaozimhSitePlugin.fetchAllChapterSubPages(
    firstUrl: String,
    host: String,
    comicId: String,
    slot: String,
): List<String> {
    val collected = LinkedHashSet<String>()
    val visited = HashSet<String>()
    var currentUrl: String? = firstUrl
    var guard = 0
    var abortedByLoop = false
    while (currentUrl != null && guard < BaozimhSitePlugin.MAX_SUB_PAGES) {
        if (!visited.add(currentUrl)) {
            // A repeated URL means the "next page" chain cycles — protective exit, not an end.
            abortedByLoop = true
            break
        }
        guard++
        val html = executeTextChecked(currentUrl, host, SiteRequestKind.PAGE)
        val doc = Jsoup.parse(html, currentUrl)
        collected.addAll(parser.extractImagesFromChapterDoc(doc))

        val nextHref = doc.select("div.next_chapter a[href]")
            .firstOrNull { anchor ->
                val text = anchor.text()
                text.contains("下一頁") || text.contains("下一页")
            }
            ?.attr("href")
            ?.takeIf { it.isNotBlank() }
        val nextParsed = nextHref
            ?.let { ComicUrl.parse(currentUrl)?.resolve(it) }
            ?.takeIf { it.isHttps && matchesContentHost(it.host) }
        val resolvedNext = nextParsed?.toString()
        currentUrl = if (resolvedNext != null &&
            (resolvedNext.contains("/comic/chapter/$comicId/${slot}.html") ||
                resolvedNext.contains("/comic/chapter/$comicId/${slot}_"))
        ) {
            resolvedNext
        } else {
            null
        }
    }
    // Reaching the traversal ceiling while still holding a next link is also protective.
    val exhaustedGuard = guard >= BaozimhSitePlugin.MAX_SUB_PAGES && currentUrl != null
    if (collected.isEmpty()) return emptyList()
    if (abortedByLoop || exhaustedGuard) {
        // Never hand a truncated prefix to the caller: it caches non-empty results and stops
        // trying other mirrors. Failing lets the next mirror attempt fetch the full set.
        throw SiteException.ParseError(
            message = "包子漫畫章节 $comicId/$slot 分页" +
                (if (abortedByLoop) "出现循环" else "达到遍历上限 ${BaozimhSitePlugin.MAX_SUB_PAGES}") +
                "，仅取得 ${collected.size} 张，拒绝作为完整章节返回",
            siteId = SiteId.BAOZIMH,
        )
    }
    return collected.toList()
}
