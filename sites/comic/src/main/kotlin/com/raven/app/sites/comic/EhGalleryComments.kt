package com.raven.app.sites.comic

import com.raven.app.core.model.CommentItem
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.nodes.Document

internal fun parseEhGalleryComments(doc: Document): List<CommentItem> =
    doc.select("#cdiv .c1").mapIndexedNotNull { idx, block ->
        val bodyEl = block.selectFirst(".c6") ?: return@mapIndexedNotNull null
        val bodyClone = bodyEl.clone()
        bodyClone.select("br").append("\\n")
        val bodyText = bodyClone.text()
            .replace("\\n", "\n")
            .lines()
            .map { HtmlUrlCleaner.cleanText(it) }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        if (bodyText.isBlank()) return@mapIndexedNotNull null

        val headerEl = block.selectFirst(".c3")
        val author = HtmlUrlCleaner.cleanText(
            headerEl?.selectFirst("a")?.text().orEmpty()
                .ifBlank {
                    headerEl?.text()?.substringAfter("by:", "").orEmpty()
                },
        ).ifBlank { "匿名" }

        val rawHeader = HtmlUrlCleaner.cleanText(headerEl?.text().orEmpty())
        val timestamp = COMMENT_TIME_REGEX.find(rawHeader)
            ?.groupValues?.getOrNull(1)
            ?.trim()
            .orEmpty()

        val scoreText = block.selectFirst(".c5 span[id^=comment_score_], .c5 span")?.text().orEmpty().trim()
        val score = COMMENT_SCORE_REGEX.find(scoreText)?.value?.toIntOrNull()
        val rawId = bodyEl.id().removePrefix("comment_").ifBlank { "c${idx + 1}" }

        CommentItem(
            id = rawId,
            author = author,
            body = bodyText,
            timestampLabel = timestamp,
            likes = score,
        )
    }

private val COMMENT_TIME_REGEX = Regex("""Posted\s+on\s+(.+?)\s+by:""", RegexOption.IGNORE_CASE)
private val COMMENT_SCORE_REGEX = Regex("""[+-]?\d+""")
