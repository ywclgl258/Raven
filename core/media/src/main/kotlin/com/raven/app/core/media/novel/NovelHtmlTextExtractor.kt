package com.raven.app.core.media.novel

import com.raven.app.core.common.RustParsers
import java.io.InputStream

/**
 * Minimal, dependency-free HTML/XHTML text extractor for EPUB spine documents.
 *
 * Strategy: drop `<script>`/`<style>`/`<head>` bodies, turn block-level tags into paragraph
 * breaks, strip the remaining tags, and decode the handful of XML entities that appear in prose.
 * It is intentionally not a full DOM parser — it only needs readable novel paragraphs.
 */
internal object NovelHtmlTextExtractor {

    private val DROP_BLOCK = Regex("(?is)<(script|style|head)\\b[^>]*>.*?</\\1\\s*>")
    private val BLOCK_BREAK = Regex(
        "(?i)</?(p|div|br|li|tr|h[1-6]|blockquote|section|article|figure|figcaption)\\b[^>]*>",
    )
    private val TAG = Regex("(?s)<[^>]*>")
    private val WHITESPACE = Regex("[\\t\\r\\f\\u000B]+")
    private val MULTI_BLANK = Regex("\\n{3,}")

    /** Extracts plain paragraph text; returns an empty list for a document with no prose. */
    fun extract(input: InputStream): List<String> {
        val html = input.bufferedReader().use { it.readText() }
        return extract(html)
    }

    fun extractChapter(bytes: ByteArray): List<String> =
        RustParsers.binary(341, bytes) { readParagraphs(NovelImportLimits.MAX_CHAPTER_CHARS) } ?: run {
            var total = 0
            extract(bytes.inputStream()).takeWhile { line ->
                total += line.length
                total <= NovelImportLimits.MAX_CHAPTER_CHARS
            }
        }

    private fun RustParsers.Frame.readParagraphs(limit: Int): List<String> = buildList {
        var total = 0
        while (hasRemaining()) {
            val line = text()
            total += line.length
            require(line.length in 1..NovelImportLimits.MAX_PARAGRAPH_CHARS && total <= limit)
            add(line)
        }
    }

    fun extract(html: String): List<String> {
        RustParsers.parseText(343, html) { readParagraphs(Int.MAX_VALUE) }?.let { return it }
        val withoutBlocks = DROP_BLOCK.replace(html, " ")
        val withBreaks = BLOCK_BREAK.replace(withoutBlocks, "\n")
        val withoutTags = TAG.replace(withBreaks, "")
        val decoded = decodeEntities(withoutTags)
        return decoded
            .replace(WHITESPACE, " ")
            .replace(MULTI_BLANK, "\n\n")
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.take(NovelImportLimits.MAX_PARAGRAPH_CHARS) }
    }

    private fun decodeEntities(raw: String): String {
        if ('&' !in raw) return raw
        return raw.replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&hellip;", "…")
            .replace("&amp;", "&")
            .let(::decodeNumericEntities)
    }

    private val NUMERIC = Regex("&#(x?)([0-9a-fA-F]+);")

    private fun decodeNumericEntities(raw: String): String =
        NUMERIC.replace(raw) { match ->
            val radix = if (match.groupValues[1].isEmpty()) 10 else 16
            val code = match.groupValues[2].toIntOrNull(radix)
            if (code == null || code !in 0..0x10FFFF) match.value else String(Character.toChars(code))
        }
}
