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

    /** Extracts plain paragraph text; returns an empty list for a document with no prose. */
    fun extract(input: InputStream): List<String> =
        extract(NovelTextDecoding.decode(input.use { it.readBytes() }))

    fun extractChapter(bytes: ByteArray): List<String> {
        if (bytes.isEmpty()) return emptyList()
        if (NovelTextDecoding.isNativeDecodableBytes(bytes)) {
            val result = RustParsers.binary(341, bytes) { readParagraphs(NovelImportLimits.MAX_CHAPTER_CHARS) }
            return checkNotNull(result) { "Rust op 341 unavailable" }
        }
        val html = NovelTextDecoding.decode(bytes)
        val lines = if (html.exceedsNovelTextPacket()) largeParagraphs(html) else extract(html).asSequence()
        var total = 0
        return lines.takeWhile { line ->
            total += line.length
            total <= NovelImportLimits.MAX_CHAPTER_CHARS
        }.toList()
    }

    private fun RustParsers.Frame.readParagraphs(limit: Int): List<String> = buildList<String> {
        var total = 0
        while (hasRemaining()) {
            val line = text()
            total += line.length
            require(line.length in 1..NovelImportLimits.MAX_PARAGRAPH_CHARS && total <= limit)
            add(line)
        }
    }

    fun extract(html: String): List<String> {
        if (html.isEmpty()) return emptyList()
        if (html.exceedsNovelTextPacket()) return largeParagraphs(html).toList()
        val result = RustParsers.largeText(343, html) { readParagraphs(Int.MAX_VALUE) }
        return checkNotNull(result) { "Rust op 343 unavailable" }
    }

    private fun largeParagraphs(html: String): Sequence<String> {
        val withoutBlocks = DROP_BLOCK.replace(html, " ")
        val withBreaks = BLOCK_BREAK.replace(withoutBlocks, "\n")
        val withoutTags = TAG.replace(withBreaks, "")
        val decoded = decodeEntities(withoutTags)
        return decoded
            .replace(WHITESPACE, " ")
            .splitToSequence('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.takeNovelText(NovelImportLimits.MAX_PARAGRAPH_CHARS) }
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
            when {
                code == null || code !in 0..0x10FFFF -> match.value
                code in 0xD800..0xDFFF -> "\uFFFD"
                else -> String(Character.toChars(code))
            }
        }
}
