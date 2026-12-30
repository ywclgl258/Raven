package com.raven.app.feature.reader.novel

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.NovelContentBlock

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

internal fun formatNovelParagraph(raw: String, indentChars: Int): String =
    checkNotNull(RustParsers.request(732, {
        text("FORMAT_PARAGRAPH")
        text(raw)
        int(indentChars)
    }) { text() }) { "Rust novel paragraph format (op 732) unavailable" }

internal fun paginateNovelContent(
    title: String,
    blocks: List<NovelContentBlock>,
    charsPerLine: Int,
    linesPerPage: Int,
    indentChars: Int,
    paragraphGapLines: Float,
): List<NovelReaderPage> = checkNotNull(RustParsers.request(732, {
    text("PAGINATE")
    flag(title.isNotBlank())
    int(charsPerLine)
    int(linesPerPage)
    int(indentChars)
    int(paragraphGapLines.toRawBits())
    int(blocks.size)
    blocks.forEach { block ->
        when (block) {
            is NovelContentBlock.Image -> {
                flag(true)
                text("")
            }
            is NovelContentBlock.Paragraph -> {
                flag(false)
                text(block.text)
            }
        }
    }
}) {
    List(count(Int.SIZE_BYTES)) {
        val items = List(count(4 * Int.SIZE_BYTES)) {
            val blockIndex = int().also { require(it in blocks.indices) }
            val isImage = flag()
            val offset = int()
            val slice = text()
            val block = blocks[blockIndex]
            NovelPageItem(
                blockIndex = blockIndex,
                block = block,
                textOverride = if (isImage) null else slice,
                charOffset = offset,
            )
        }
        NovelReaderPage(items)
    }
}) { "Rust novel pagination (op 732) unavailable" }

internal fun findPageIndexForBlock(pages: List<NovelReaderPage>, blockIndex: Int): Int {
    if (pages.isEmpty() || blockIndex <= 0) return 0
    val found = pages.indexOfFirst { page -> page.items.any { it.blockIndex >= blockIndex } }
    return if (found >= 0) found else pages.lastIndex
}
