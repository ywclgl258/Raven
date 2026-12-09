package com.raven.app.sites.novel

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.SiteId
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/** HTML parsing for SF轻小说 lists, ranking, detail, catalog and chapter pages. */
internal object SfacgParsers {
    private val NOVEL_PATH_REGEX = Regex("""^/Novel/(\d+)/?$""")
    private val CHAPTER_PATH_REGEX = Regex("""^/Novel/(\d+)/(\d+)/(\d+)/$""")
    private val WORDS_REGEX = Regex("""(\d+)\s*字""")
    private const val META_PREFIX = "综合信息"

    fun parseBookList(html: String): List<MediaItem> {
        val doc = Jsoup.parse(html, SfacgDescriptor.BASE_URL)
        return doc.select("ul:has(li.Conjunction)").mapNotNull { item -> parseBookCard(item) }
    }

    fun parseRanking(html: String): List<MediaItem> {
        val doc = Jsoup.parse(html, SfacgDescriptor.BASE_URL)
        return doc.select("li.bd_PHB_list").mapNotNull { row ->
            val anchor = row.selectFirst("span a[href]") ?: return@mapNotNull null
            val novelId = novelIdOf(anchor.attr("href")) ?: return@mapNotNull null
            val title = anchor.text().trim()
            if (title.isEmpty()) return@mapNotNull null
            MediaItem(
                siteId = SiteId.SFACG,
                id = novelId,
                url = SfacgDescriptor.novelUrl(novelId),
                kind = MediaKind.NOVEL,
                title = title,
            )
        }
    }

    fun parseNovelDetail(novelId: String, detailHtml: String, catalogHtml: String): NovelDetail {
        val doc = Jsoup.parse(detailHtml, SfacgDescriptor.BASE_URL)
        val keywords = doc.selectFirst("meta[name=keywords]")?.attr("content").orEmpty()
        val keywordParts = keywords.split(',').map { it.trim() }
        val title = doc.selectFirst("h4.book-title")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: keywordParts.firstOrNull()?.takeIf { it.isNotEmpty() }
            ?: "轻小说 " + novelId
        val cover = resolveImage(doc.selectFirst("div.books-box div.figure img"))
        val description = doc.selectFirst("p.summary")?.text()?.trim().orEmpty()
        val authorName = keywordParts.getOrNull(1)?.takeIf { it.isNotEmpty() }
        val author = authorName?.let { AuthorRef(id = it, name = it) }
        val volumes = parseCatalog(novelId, catalogHtml)
        val item = MediaItem(
            siteId = SiteId.SFACG,
            id = novelId,
            url = SfacgDescriptor.novelUrl(novelId),
            kind = MediaKind.NOVEL,
            title = title,
            coverUrl = cover,
            pageCount = volumes.sumOf { it.chapters.size }.takeIf { it > 0 },
            author = author,
        )
        return NovelDetail(
            item = item,
            description = description,
            authors = listOfNotNull(author),
            volumes = volumes,
        )
    }

    fun parseCatalog(novelId: String, catalogHtml: String): List<NovelVolume> {
        val doc = Jsoup.parse(catalogHtml, SfacgDescriptor.BASE_URL)
        return doc.select("div.story-catalog").mapNotNull { block ->
            val volumeTitle = block.selectFirst("h3.catalog-title")?.text()?.trim().orEmpty()
            val chapters = block.select("div.catalog-list ul li a[href]").mapNotNull { anchor ->
                val path = normalizePath(anchor.attr("href")) ?: return@mapNotNull null
                val match = CHAPTER_PATH_REGEX.matchEntire(path) ?: return@mapNotNull null
                if (match.groupValues[1] != novelId) return@mapNotNull null
                val chapterTitle = anchor.attr("title").trim().ifEmpty { anchor.text().trim() }
                if (chapterTitle.isEmpty()) return@mapNotNull null
                NovelChapterRef(
                    id = match.groupValues[3],
                    title = chapterTitle,
                    url = SfacgDescriptor.BASE_URL + path,
                    volumeTitle = volumeTitle,
                )
            }
            if (chapters.isEmpty()) null else NovelVolume(title = volumeTitle.ifBlank { "正文" }, chapters = chapters)
        }
    }

    fun parseChapterPage(html: String): Pair<String, List<NovelContentBlock>> {
        val doc = Jsoup.parse(html, SfacgDescriptor.BASE_URL)
        val title = doc.title().split(" - ").getOrNull(1)?.trim().orEmpty()
        val container = doc.selectFirst("div#ChapterBody")
            ?: return title to emptyList()
        val blocks = container.select("p").mapNotNull { paragraph ->
            paragraph.text().trim().takeIf { it.isNotEmpty() }?.let(NovelContentBlock::Paragraph)
        }
        val fallback = if (blocks.isEmpty()) {
            container.text().trim().takeIf { it.isNotEmpty() }
                ?.let { listOf(NovelContentBlock.Paragraph(it)) }
                .orEmpty()
        } else {
            blocks
        }
        return title to fallback
    }

    fun parseNovelPath(path: String?): Pair<String, String?>? {
        if (path == null) return null
        NOVEL_PATH_REGEX.matchEntire(path)?.let { return it.groupValues[1] to null }
        CHAPTER_PATH_REGEX.matchEntire(path)?.let { return it.groupValues[1] to it.groupValues[3] }
        return null
    }

    private fun parseBookCard(item: Element): MediaItem? {
        val anchor = item.selectFirst("strong a[href]") ?: return null
        val novelId = novelIdOf(anchor.attr("href")) ?: return null
        val title = anchor.text().trim()
        if (title.isEmpty()) return null
        val lines = item.wholeText().split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val metaIndex = lines.indexOfFirst { it.startsWith(META_PREFIX) }
        val summary = if (metaIndex >= 0) lines.drop(metaIndex + 1).joinToString("\n") else ""
        val wordCount = lines.getOrNull(metaIndex).orEmpty().let { meta ->
            WORDS_REGEX.find(meta)?.groupValues?.get(1)?.toIntOrNull()
        }
        val cover = resolveImage(item.selectFirst("img"))
        val authorName = item.selectFirst("a[href^=/Club/]")?.text()?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: authorFromMeta(lines.getOrNull(metaIndex))
        return MediaItem(
            siteId = SiteId.SFACG,
            id = novelId,
            url = SfacgDescriptor.novelUrl(novelId),
            kind = MediaKind.NOVEL,
            title = title,
            coverUrl = cover,
            author = authorName?.takeIf { it.isNotEmpty() }?.let { AuthorRef(id = it, name = it) },
            extra = buildMap {
                summary.takeIf { it.isNotEmpty() }?.let { put("summary", it) }
                wordCount?.let { put("wordCount", it.toString()) }
            },
        )
    }

    private fun novelIdOf(href: String): String? =
        normalizePath(href)?.let { path -> NOVEL_PATH_REGEX.matchEntire(path)?.groupValues?.get(1) }

    private fun normalizePath(href: String?): String? {
        val raw = href?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            raw.startsWith("https://book.sfacg.com/") -> raw.removePrefix("https://book.sfacg.com")
            raw.startsWith("http://book.sfacg.com/") -> raw.removePrefix("http://book.sfacg.com")
            raw.startsWith("/") -> raw
            else -> null
        }?.substringBefore('#')?.substringBefore('?')
    }

    private fun authorFromMeta(metaLine: String?): String? = metaLine
        ?.removePrefix(META_PREFIX)
        ?.trim()
        ?.removePrefix("：")
        ?.trim()
        ?.substringBefore('/')
        ?.trim()
        ?.takeIf { it.isNotEmpty() && !it.first().isDigit() }

    private fun resolveImage(img: Element?): String {
        if (img == null) return ""
        val candidates = listOf(img.attr("data-original"), img.attr("data-src"), img.attr("src"))
        for (raw in candidates) {
            val cleaned = raw.trim()
            if (cleaned.isEmpty() || cleaned.startsWith("data:")) continue
            return when {
                cleaned.startsWith("https://") -> cleaned
                cleaned.startsWith("http://") -> "https://" + cleaned.removePrefix("http://")
                cleaned.startsWith("//") -> "https:" + cleaned
                cleaned.startsWith("/") -> SfacgDescriptor.BASE_URL + cleaned
                else -> ""
            }
        }
        return ""
    }
}
