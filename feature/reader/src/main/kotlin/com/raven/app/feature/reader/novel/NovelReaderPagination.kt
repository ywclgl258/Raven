package com.raven.app.feature.reader.novel

import com.raven.app.core.model.NovelContentBlock
import kotlin.math.ceil

internal data class NovelPageItem(
    val blockIndex: Int,
    val block: NovelContentBlock,
    val textOverride: String? = null,
    /** Offset of [textOverride] inside the formatted paragraph, so highlights land correctly. */
    val charOffset: Int = 0,
)

internal data class NovelReaderPage(
    val items: List<NovelPageItem>,
)

internal fun formatNovelParagraph(raw: String, indentChars: Int): String {
    val trimmed = raw.trimStart { it.isWhitespace() || it == '\u3000' }.trimEnd()
    if (trimmed.isEmpty()) return ""
    val prefix = "\u3000".repeat(indentChars.coerceIn(0, 4))
    return prefix + trimmed
}

internal fun paginateNovelContent(
    title: String,
    blocks: List<NovelContentBlock>,
    charsPerLine: Int,
    linesPerPage: Int,
    indentChars: Int,
    paragraphGapLines: Float,
): List<NovelReaderPage> {
    val safeCols = charsPerLine.coerceAtLeast(10)
    val safeRows = linesPerPage.coerceAtLeast(4)
    val gapLines = paragraphGapLines.coerceAtLeast(0.2f)
    val pages = mutableListOf<NovelReaderPage>()
    val currentItems = mutableListOf<NovelPageItem>()
    var usedLines = if (title.isNotBlank()) 2.6f else 0f

    fun flushPage() {
        if (currentItems.isNotEmpty()) {
            pages += NovelReaderPage(currentItems.toList())
            currentItems.clear()
        }
        usedLines = 0f
    }

    blocks.forEachIndexed { index, block ->
        when (block) {
            is NovelContentBlock.Image -> {
                flushPage()
                pages += NovelReaderPage(listOf(NovelPageItem(blockIndex = index, block = block)))
            }
            is NovelContentBlock.Paragraph -> {
                val formatted = formatNovelParagraph(block.text, indentChars)
                if (formatted.isEmpty()) return@forEachIndexed
                val wrapped = wrapParagraphLines(formatted, safeCols)
                var cursor = 0
                var charCursor = 0
                while (cursor < wrapped.size) {
                    val remainingRows = (safeRows - usedLines).toInt()
                    if (remainingRows <= 0) {
                        flushPage()
                        continue
                    }
                    val takeCount = remainingRows.coerceAtMost(wrapped.size - cursor)
                    val sliceText = wrapped.subList(cursor, cursor + takeCount).joinToString("")
                    currentItems += NovelPageItem(blockIndex = index, block = block, textOverride = sliceText, charOffset = charCursor)
                    usedLines += takeCount.toFloat() + if (cursor + takeCount == wrapped.size) gapLines else 0f
                    charCursor += sliceText.length
                    cursor += takeCount
                    if (cursor < wrapped.size || usedLines >= safeRows) {
                        flushPage()
                    }
                }
            }
        }
    }
    flushPage()
    return if (pages.isEmpty()) listOf(NovelReaderPage(emptyList())) else pages
}

internal fun findPageIndexForBlock(pages: List<NovelReaderPage>, blockIndex: Int): Int {
    if (pages.isEmpty() || blockIndex <= 0) return 0
    val found = pages.indexOfFirst { page -> page.items.any { it.blockIndex >= blockIndex } }
    return if (found >= 0) found else pages.lastIndex
}

private fun wrapParagraphLines(text: String, charsPerLine: Int): List<String> {
    if (text.isEmpty()) return emptyList()
    val lines = ArrayList<String>(ceil(text.length / charsPerLine.toDouble()).toInt().coerceAtLeast(1))
    var start = 0
    var visualUnits = 0f
    for (i in text.indices) {
        val ch = text[i]
        visualUnits += if (ch.code <= 0x7F) 0.55f else 1.0f
        if (visualUnits >= charsPerLine && i >= start) {
            lines += text.substring(start, i + 1)
            start = i + 1
            visualUnits = 0f
        }
    }
    if (start < text.length) {
        lines += text.substring(start)
    }
    return lines
}
