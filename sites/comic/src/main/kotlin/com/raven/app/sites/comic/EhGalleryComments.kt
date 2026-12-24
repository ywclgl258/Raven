package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.CommentItem
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

internal fun parseEhGalleryComments(html: String): List<CommentItem> =
    nativeComments(html) ?: fallbackComments(Jsoup.parse(html))

internal fun parseEhGalleryComments(doc: Document): List<CommentItem> =
    nativeComments(doc.outerHtml()) ?: fallbackComments(doc)

private fun nativeComments(html: String): List<CommentItem>? =
    RustParsers.request(393, { text(html) }) {
        buildList {
            while (hasRemaining()) add(CommentItem(text(), text(), text(), text(), likes = text().toIntOrNull()))
        }
    }

private fun fallbackComments(doc: Document): List<CommentItem> =
    doc.select("#cdiv .c1").mapIndexedNotNull { idx, block ->
        val content = block.selectFirst(".c6") ?: return@mapIndexedNotNull null
        val copy = content.clone()
        copy.select("br").append("\\n")
        val body = copy.text().replace("\\n", "\n").lines()
            .map(HtmlUrlCleaner::cleanText).filter { it.isNotEmpty() }.joinToString("\n")
        if (body.isBlank()) return@mapIndexedNotNull null
        val heading = block.selectFirst(".c3")
        val header = heading?.text().orEmpty()
        val author = HtmlUrlCleaner.cleanText(
            heading?.selectFirst("a")?.text().orEmpty().ifBlank { header.substringAfter("by:", "") },
        )
        val score = block.selectFirst(".c5 span[id^=comment_score_], .c5 span")?.text().orEmpty()
        CommentItem(
            id = content.id().removePrefix("comment_").ifBlank { "c${idx + 1}" },
            author = author.ifBlank { "匿名" },
            body = body,
            timestampLabel = COMMENT_TIME_REGEX.find(HtmlUrlCleaner.cleanText(header))?.groupValues?.getOrNull(1)?.trim().orEmpty(),
            likes = COMMENT_SCORE_REGEX.find(score)?.value?.toIntOrNull(),
        )
    }

private val COMMENT_TIME_REGEX = Regex("""Posted\s+on\s+(.+?)\s+by:""", RegexOption.IGNORE_CASE)
private val COMMENT_SCORE_REGEX = Regex("""[+-]?\d+""")
