package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.CommentItem
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.nodes.Document

private data class CommentFields(
    val position: Int, val id: String, val body: String, val author: String, val header: String, val score: String,
)

internal fun parseEhGalleryComments(doc: Document): List<CommentItem> {
    val rows = doc.select("#cdiv .c1").mapIndexedNotNull { idx, block ->
        val body = block.selectFirst(".c6") ?: return@mapIndexedNotNull null
        val copy = body.clone()
        copy.select("br").append("\\n")
        val header = block.selectFirst(".c3")
        CommentFields(
            idx + 1, body.id(), copy.text(), header?.selectFirst("a")?.text().orEmpty(), header?.text().orEmpty(),
            block.selectFirst(".c5 span[id^=comment_score_], .c5 span")?.text().orEmpty().trim(),
        )
    }
    if (rows.isEmpty()) return emptyList()
    return RustParsers.request(393, {
        int(rows.size)
        rows.forEach {
            int(it.position)
            text(it.id)
            text(it.body)
            text(it.author)
            text(it.header)
            text(it.score)
        }
    }) {
        buildList {
            while (hasRemaining()) add(CommentItem(text(), text(), text(), text(), likes = text().toIntOrNull()))
        }
    } ?: rows.mapNotNull { row ->
        val body = row.body.replace("\\n", "\n").lines()
            .map(HtmlUrlCleaner::cleanText).filter { it.isNotEmpty() }.joinToString("\n")
        if (body.isBlank()) return@mapNotNull null
        val author = HtmlUrlCleaner.cleanText(row.author.ifBlank { row.header.substringAfter("by:", "") })
        val header = HtmlUrlCleaner.cleanText(row.header)
        CommentItem(
            id = row.id.removePrefix("comment_").ifBlank { "c${row.position}" },
            author = author.ifBlank { "匿名" },
            body = body,
            timestampLabel = COMMENT_TIME_REGEX.find(header)?.groupValues?.getOrNull(1)?.trim().orEmpty(),
            likes = COMMENT_SCORE_REGEX.find(row.score)?.value?.toIntOrNull(),
        )
    }
}

private val COMMENT_TIME_REGEX = Regex("""Posted\s+on\s+(.+?)\s+by:""", RegexOption.IGNORE_CASE)
private val COMMENT_SCORE_REGEX = Regex("""[+-]?\d+""")
