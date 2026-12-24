package com.raven.app.core.media.novel

import com.raven.app.core.common.RustParsers

internal const val MAX_NATIVE_TEXT_BYTES = 16 shl 20

internal fun String.exceedsNovelTextPacket(): Boolean =
    length > MAX_NATIVE_TEXT_BYTES ||
        (length > MAX_NATIVE_TEXT_BYTES / 3 && encodeToByteArray().size > MAX_NATIVE_TEXT_BYTES)

internal fun String.takeNovelText(limit: Int): String =
    if (limit in 1 until length && this[limit - 1].isHighSurrogate() && this[limit].isLowSurrogate()) {
        take(limit - 1)
    } else {
        take(limit)
    }

/**
 * Splits decoded TXT into chapters. Recognizes common Chinese headings (`第X章/卷/回/节/集`,
 * `Chapter N`, `序章/楔子/番外/后记`). When nothing matches — or matches are too sparse — it falls
 * back to fixed-size character chunks so the whole book is always readable.
 */
object TxtNovelParser {

    private val HEADING = Regex(
        "^\\s*(第\\s*[0-9零一二三四五六七八九十百千万两]+\\s*[章卷回节集部篇]\\b.*|" +
            "chapter\\s+[0-9ivxlcdm]+.*|序章.*|楔子.*|引子.*|前言.*|尾声.*|后记.*|番外.*|终章.*)$",
        RegexOption.IGNORE_CASE,
    )
    private val BLANK_LINE = Regex("\\n\\s*\\n")

    // Raw files can reach 64 MiB. JNI accepts 16 MiB and the platform supplies GB18030.
    internal fun parseBytes(bytes: ByteArray, fallbackTitle: String): NovelImportBook {
        require(bytes.isNotEmpty()) { "TXT 文件为空" }
        if (NovelTextDecoding.isNativeDecodableBytes(bytes)) {
            val result = RustParsers.binary(340, bytes) { readBook(fallbackTitle) }
            return checkNotNull(result) { "Rust op 340 unavailable" }.getOrThrow()
        }
        return parse(NovelTextDecoding.decode(bytes), fallbackTitle)
    }

    private fun RustParsers.Frame.readBook(fallbackTitle: String): Result<NovelImportBook> {
        // Report domain errors outside Frame.decode, which catches validation exceptions.
        if (!hasRemaining()) return Result.failure(IllegalArgumentException("TXT 文件为空"))
        val title = text().ifEmpty { fallbackTitle }
        val chapters = buildList<NovelImportChapter> {
            while (hasRemaining()) {
                require(size < NovelImportLimits.MAX_CHAPTERS)
                val heading = text()
                val count = int()
                require(heading.length <= 80 && count > 0)
                val paragraphs = buildList<String> {
                    repeat(count) {
                        val line = text()
                        require(line.length in 1..NovelImportLimits.MAX_PARAGRAPH_CHARS)
                        add(line)
                    }
                }
                add(NovelImportChapter(id = "txt-$size", title = heading, paragraphs = paragraphs))
            }
        }
        return Result.success(NovelImportBook(title = title, chapters = chapters))
    }

    fun parse(raw: String, fallbackTitle: String = "本地小说"): NovelImportBook {
        require(raw.isNotEmpty()) { "TXT 文件为空" }
        // Transcoding to UTF-8 can expand a file beyond the JNI packet limit.
        if (!raw.exceedsNovelTextPacket()) {
            val result = RustParsers.largeText(342, raw) { readBook(fallbackTitle) }
            return checkNotNull(result) { "Rust op 342 unavailable" }.getOrThrow()
        }
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
        require(normalized.isNotEmpty()) { "TXT 文件为空" }
        val title = normalized.lineSequence().firstOrNull { it.isNotBlank() }
            ?.trim()?.take(NovelImportLimits.MAX_TITLE_LENGTH)
            ?.takeIf { it.length <= 60 && !HEADING.matches(it) }
            ?: fallbackTitle
        val chapters = splitChapters(normalized)
        return NovelImportBook(title = title, chapters = chapters)
    }

    private fun splitChapters(text: String): List<NovelImportChapter> {
        val lines = text.split('\n')
        val headingIndices = lines.indices.filter { lines[it].let(HEADING::matches) }
        val chapters = if (headingIndices.size >= 2) {
            buildFromHeadings(lines, headingIndices)
        } else {
            emptyList()
        }
        return chapters.ifEmpty { chunkFallback(text) }
    }

    private fun buildFromHeadings(lines: List<String>, headings: List<Int>): List<NovelImportChapter> {
        val chapters = mutableListOf<NovelImportChapter>()
        headings.forEachIndexed { index, start ->
            if (chapters.size >= NovelImportLimits.MAX_CHAPTERS) return@forEachIndexed
            val end = headings.getOrNull(index + 1) ?: lines.size
            val heading = lines[start].trim().takeNovelText(80)
            val body = lines.subList(start + 1, end).joinToString("\n")
            val paragraphs = toParagraphs(body)
            if (paragraphs.isNotEmpty()) {
                chapters += NovelImportChapter(id = "txt-${chapters.size}", title = heading, paragraphs = paragraphs)
            }
        }
        return chapters
    }

    private fun chunkFallback(text: String): List<NovelImportChapter> {
        val chunkSize = NovelImportLimits.TXT_FALLBACK_CHUNK_CHARS
        val chapters = mutableListOf<NovelImportChapter>()
        var start = 0
        while (start < text.length && chapters.size < NovelImportLimits.MAX_CHAPTERS) {
            var end = minOf(start + chunkSize, text.length)
            if (end < text.length) {
                // Prefer a paragraph break so chunks do not cut mid-sentence.
                val breakAt = text.lastIndexOf('\n', end).takeIf { it > start + chunkSize / 2 }
                if (breakAt != null) end = breakAt
                else if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
            }
            val body = text.substring(start, end)
            val paragraphs = toParagraphs(body)
            if (paragraphs.isNotEmpty()) {
                chapters += NovelImportChapter(
                    id = "txt-${chapters.size}",
                    title = paragraphs.first().takeNovelText(40),
                    paragraphs = paragraphs,
                )
            }
            start = end
        }
        check(chapters.isNotEmpty()) { "TXT 中没有可读的正文" }
        return chapters
    }

    private fun toParagraphs(body: String): List<String> =
        BLANK_LINE.split(body)
            .flatMap { block -> block.split('\n') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.takeNovelText(NovelImportLimits.MAX_PARAGRAPH_CHARS) }
}
