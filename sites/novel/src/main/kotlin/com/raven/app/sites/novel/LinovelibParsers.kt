package com.raven.app.sites.novel

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.pageUriOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.select.Selector

internal object LinovelibParsers {
    private val NOVEL_ID_REGEX = Regex("""^/novel/(\d+)\.html$""")
    private val CATALOG_ID_REGEX = Regex("""^/novel/(\d+)/catalog/?$""")
    private val CHAPTER_LINK_REGEX = Regex("""^/novel/(\d+)/(\d+)\.html$""")
    private val CHAPTER_SUBPAGE_REGEX = Regex("""^/novel/(\d+)/(\d+)_(\d+)\.html$""")
    private const val PLACEHOLDER_COVER = "book-cover-no.svg"

    internal data class ParsedPageFragment(
        val title: String,
        val blocks: List<NovelContentBlock>,
        val prevHref: String?,
        val nextHref: String?,
        val continuation: String? = null,
    )

    private val publicationStates = mapOf(
        "连载" to "连载中", "连载中" to "连载中", "完结" to "已完结", "已完结" to "已完结",
        "連載" to "连载中", "連載中" to "连载中", "完結" to "已完结", "已完結" to "已完结",
    )

    fun parseTopList(html: String): List<MediaItem> =
        parseTopPage(html, 1).first

    fun parseTopPage(html: String, currentPage: Int): Pair<List<MediaItem>, Boolean?> {
        val ranking = RustParsers.request(317, {
            int(currentPage)
            text(html)
        }) {
            val pageState = int()
            require(pageState in -1..1)
            val items = buildList {
                while (hasRemaining()) {
                    val novelId = text()
                    require(novelId.isNotEmpty() && novelId.all { it in '0'..'9' })
                    val title = text()
                    val cover = resolveImageUrl(text())
                    val author = text()
                    val summary = text()
                    val count = int()
                    require(count in 0..html.length)
                    val tags = buildList {
                        repeat(count) { add(text().let { TagRef(slug = it, label = it) }) }
                    }
                    add(rankingItem(novelId, title, cover, author, summary, tags))
                }
            }
            items to pageState.takeIf { it >= 0 }?.let { it == 1 }
        }
        if (ranking == null) throw SiteException.ParseError("轻小说排行榜解析失败", siteId = SiteId.LINOVELIB)
        return ranking
    }

    private fun rankingItem(
        novelId: String,
        title: String,
        cover: String,
        authorName: String,
        summary: String,
        tags: List<TagRef>,
    ) = MediaItem(
        siteId = SiteId.LINOVELIB,
        id = novelId,
        url = "${LinovelibDescriptor.BASE_URL}/novel/$novelId.html",
        kind = MediaKind.NOVEL,
        title = title,
        coverUrl = cover,
        author = authorName.takeIf { it.isNotEmpty() }?.let {
            AuthorRef(id = it, name = it, url = authorProfileUrl(it))
        },
        tags = tags,
        extra = buildMap {
            if (summary.isNotEmpty()) put("summary", summary)
            val labels = tags.map { it.label }
            labels.firstOrNull { it.endsWith("文库") || it.endsWith("文庫") }?.let { put("filter.文库", it) }
            labels.firstNotNullOfOrNull { publicationStates[it] }?.let { put("status", it) }
        },
    )

    internal fun rustDetail(novelId: String, detailHtml: String, catalogHtml: String): NovelDetail? =
        RustParsers.parseText(320, detailHtml) {
            val title = text()
            val cover = resolveImageUrl(text())
            val authorName = text()
            val authorUrl = text()
            val status = text()
            val imprint = text()
            val description = text()
            val tags = buildList {
                while (hasRemaining()) add(text().let { TagRef(slug = it, label = it) })
            }
            buildDetail(novelId, catalogHtml, title, cover, authorName, authorUrl, status, imprint, tags, description)
        }

    fun parseNovelDetail(novelId: String, detailHtml: String, catalogHtml: String): NovelDetail =
        rustDetail(novelId, detailHtml, catalogHtml)
            ?: throw SiteException.ParseError("轻小说详情解析失败", siteId = SiteId.LINOVELIB)

    private fun buildDetail(
        novelId: String,
        catalogHtml: String,
        title: String,
        cover: String,
        authorName: String,
        authorUrl: String,
        statusLabel: String,
        imprint: String,
        tagRefs: List<TagRef>,
        description: String,
    ): NovelDetail {
        val volumes = parseCatalog(novelId, catalogHtml)
        val canonicalUrl = "${LinovelibDescriptor.BASE_URL}/novel/$novelId.html"
        val safeAuthorUrl = authorUrl
            .let { if (it.startsWith("/")) "${LinovelibDescriptor.BASE_URL}$it" else it }
            .takeIf { LinovelibDescriptor.descriptor.pageUriOrNull(it) != null }
            .orEmpty()
        val authorRef = authorName.takeIf { it.isNotEmpty() }?.let {
            AuthorRef(id = it, name = it, url = safeAuthorUrl.ifBlank { authorProfileUrl(it) })
        }
        val item = MediaItem(
            siteId = SiteId.LINOVELIB,
            id = novelId,
            url = canonicalUrl,
            kind = MediaKind.NOVEL,
            title = title.ifBlank { "轻小说 $novelId" },
            coverUrl = cover,
            pageCount = volumes.sumOf { it.chapters.size },
            author = authorRef,
            tags = tagRefs,
        )
        return NovelDetail(
            item = item,
            description = description,
            statusLabel = statusLabel,
            imprint = imprint,
            authors = listOfNotNull(authorRef),
            tags = tagRefs,
            volumes = volumes,
        )
    }

    fun parseCatalog(novelId: String, catalogHtml: String): List<NovelVolume> {
        if (catalogHtml.isBlank()) return emptyList()
        return rustCatalog(novelId, catalogHtml)
            ?: throw SiteException.ParseError("轻小说目录解析失败", siteId = SiteId.LINOVELIB)
    }

    internal fun rustCatalog(novelId: String, html: String): List<NovelVolume>? =
        RustParsers.catalog(html, novelId) {
            buildList {
                while (hasRemaining()) {
                    val volume = text()
                    val image = resolveImageUrl(text())
                    val count = int()
                    require(count in 1..html.length)
                    val chapters = List(count) {
                        val id = text()
                        val url = "${LinovelibDescriptor.BASE_URL}/novel/$novelId/$id.html"
                        NovelChapterRef(id, text(), url, volume)
                    }
                    add(NovelVolume(volume, image, chapters))
                }
            }
        }

    internal fun kotlinCatalog(novelId: String, catalogHtml: String): List<NovelVolume> {
        val doc = Jsoup.parse(catalogHtml, LinovelibDescriptor.BASE_URL)
        val heading = Selector.evaluatorOf("h2.v-line")
        val cover = Selector.evaluatorOf("a.volume-cover img")
        val links = Selector.evaluatorOf("ul.chapter-list li a[href]")
        val chapter = CHAPTER_LINK_REGEX.toPattern().matcher("")
        return doc.select("div#volume-list div.volume").mapNotNull { vol ->
            val volumeTitle = vol.selectFirst(heading)?.text()?.trim().orEmpty()
            val volumeCover = resolveImageAttr(vol.selectFirst(cover))
            val chapters = vol.select(links).mapNotNull { a ->
                val path = normalizePath(a.attr("href")) ?: return@mapNotNull null
                if (!chapter.reset(path).matches() || chapter.group(1) != novelId) return@mapNotNull null
                val chapterId = chapter.group(2) ?: return@mapNotNull null
                val chapterTitle = a.text().trim()
                if (chapterTitle.isEmpty()) return@mapNotNull null
                NovelChapterRef(
                    id = chapterId,
                    title = chapterTitle,
                    url = "${LinovelibDescriptor.BASE_URL}$path",
                    volumeTitle = volumeTitle,
                )
            }
            if (chapters.isEmpty()) null else NovelVolume(volumeTitle, volumeCover, chapters)
        }
    }

    fun chapterStep(html: String, novel: String, chapter: String, first: Boolean): ParsedPageFragment {
        val result = RustParsers.request(332, {
            text(novel)
            text(chapter)
            flag(first)
            text(html)
        }) {
            val title = text()
            val previous = text().ifEmpty { null }
            val next = text().ifEmpty { null }
            val continuation = text().ifEmpty { null }
            require(continuation == null || next == null)
            ParsedPageFragment(title, readBlocks(), previous, next, continuation)
        }
        if (result == null) throw SiteException.ParseError("轻小说章节解析失败", siteId = SiteId.LINOVELIB)
        return result
    }

    private fun RustParsers.Frame.readBlocks(): List<NovelContentBlock> = buildList {
        while (hasRemaining()) {
            when (int()) {
                0 -> add(NovelContentBlock.Paragraph(text()))
                1 -> {
                    val url = resolveImageUrl(text())
                    if (url.isNotEmpty()) add(NovelContentBlock.Image(url, referer = "${LinovelibDescriptor.BASE_URL}/"))
                }
                else -> throw IllegalArgumentException("Unknown novel block")
            }
        }
    }

    fun parseChapterPage(html: String): ParsedPageFragment {
        val result = RustParsers.parseText(316, html) {
            val title = text()
            val prev = normalizePath(text())
            val next = normalizePath(text())
            ParsedPageFragment(title, readBlocks(), prev, next)
        }
        if (result == null) throw SiteException.ParseError("轻小说章节解析失败", siteId = SiteId.LINOVELIB)
        return result
    }

    fun isSameChapterSubpage(novelId: String, chapterId: String, path: String?): Boolean {
        val match = path?.let { CHAPTER_SUBPAGE_REGEX.matchEntire(it) } ?: return false
        return match.groupValues[1] == novelId && match.groupValues[2] == chapterId
    }

    fun parseNovelPath(path: String?): Pair<String, String?>? {
        if (path == null) return null
        NOVEL_ID_REGEX.matchEntire(path)?.let { return it.groupValues[1] to null }
        CATALOG_ID_REGEX.matchEntire(path)?.let { return it.groupValues[1] to null }
        CHAPTER_LINK_REGEX.matchEntire(path)?.let { return it.groupValues[1] to it.groupValues[2] }
        CHAPTER_SUBPAGE_REGEX.matchEntire(path)?.let { return it.groupValues[1] to it.groupValues[2] }
        return null
    }

    private fun authorProfileUrl(name: String): String =
        "${LinovelibDescriptor.BASE_URL}/authorarticle/${HtmlUrlCleaner.encodePathSegment(name)}.html"

    private fun resolveImageAttr(img: Element?): String {
        if (img == null) return ""
        val candidates = listOf(img.attr("data-original"), img.attr("data-src"), img.attr("src"))
        for (raw in candidates) {
            val cleaned = raw.trim()
            if (cleaned.isEmpty() || cleaned.startsWith("data:") || cleaned.contains(PLACEHOLDER_COVER)) continue
            return resolveImageUrl(cleaned)
        }
        return ""
    }

    private fun resolveImageUrl(cleaned: String) = when {
        cleaned.startsWith("https://") -> cleaned
        cleaned.startsWith("//") -> "https:$cleaned"
        cleaned.startsWith("/") -> "${LinovelibDescriptor.BASE_URL}$cleaned"
        else -> ""
    }

    internal fun normalizePath(href: String?): String? {
        val raw = href?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            raw.startsWith("https://www.linovelib.com/") -> raw.removePrefix("https://www.linovelib.com")
            raw.startsWith("https://linovelib.com/") -> raw.removePrefix("https://linovelib.com")
            raw.startsWith("/") -> raw
            else -> null
        }?.substringBefore('#')?.substringBefore('?')
    }
}
