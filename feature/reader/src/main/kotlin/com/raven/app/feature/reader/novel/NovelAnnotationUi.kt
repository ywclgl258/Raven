package com.raven.app.feature.reader.novel

import androidx.compose.ui.graphics.Color
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.NovelAnnotation

/** A long-press selection inside one paragraph; offsets are relative to the raw block text. */
data class NovelSelection(
    val blockIndex: Int,
    val startOffset: Int,
    val endOffset: Int,
    val excerpt: String,
)

/** One selectable highlight colour; the id is persisted on [NovelAnnotation.color]. */
data class NovelHighlightOption(val id: String, val label: String)

internal val NOVEL_HIGHLIGHT_OPTIONS: List<NovelHighlightOption> = listOf(
    NovelHighlightOption("AMBER", "琥珀"),
    NovelHighlightOption("CRIMSON", "绯红"),
    NovelHighlightOption("TEAL", "青绿"),
    NovelHighlightOption("BLUE", "雾蓝"),
)

internal const val DEFAULT_NOVEL_HIGHLIGHT_COLOR: String = "AMBER"

/** Resolves a persisted colour id to a translucent reading highlight using theme tokens only. */
internal fun novelHighlightColor(id: String?, colors: RavenExtendedColors): Color = when (id) {
    "CRIMSON" -> colors.crimson.copy(alpha = 0.28f)
    "TEAL" -> colors.success.copy(alpha = 0.26f)
    "BLUE" -> colors.focusRing.copy(alpha = 0.30f)
    else -> colors.warning.copy(alpha = 0.30f)
}

/** Persisted bookmark rows use [NovelAnnotation.NO_SPAN]; highlights/notes carry a char span. */
internal fun NovelAnnotation.isBookmark(): Boolean = startOffset == NovelAnnotation.NO_SPAN

internal fun List<NovelAnnotation>.forBlock(blockIndex: Int): List<NovelAnnotation> =
    filter { it.blockIndex == blockIndex }

/**
 * Formatted paragraph plus the mapping needed to convert between raw-text offsets (persisted)
 * and display offsets (rendered). Leading whitespace is stripped before the full-width indent.
 */
internal data class NovelFormattedParagraph(
    val text: String,
    val prefixStart: Int,
    val indentLength: Int,
    val contentLength: Int,
)

private const val FULL_WIDTH_SPACE = '\u3000'

internal fun buildNovelFormattedParagraph(raw: String, indentChars: Int): NovelFormattedParagraph {
    val prefixStart = raw.indexOfFirst { it != FULL_WIDTH_SPACE && !it.isWhitespace() }
        .let { if (it < 0) raw.length else it }
    val trimmed = raw.substring(prefixStart).trimEnd()
    val indentLength = indentChars.coerceIn(0, 4)
    val text = if (trimmed.isEmpty()) "" else FULL_WIDTH_SPACE.toString().repeat(indentLength) + trimmed
    return NovelFormattedParagraph(
        text = text,
        prefixStart = prefixStart,
        indentLength = if (trimmed.isEmpty()) 0 else indentLength,
        contentLength = trimmed.length,
    )
}

/** Raw offset → formatted offset, clamped to the trimmed content span. */
internal fun rawOffsetToFormatted(paragraph: NovelFormattedParagraph, rawOffset: Int): Int {
    if (paragraph.contentLength <= 0) return 0
    val clamped = rawOffset.coerceIn(paragraph.prefixStart, paragraph.prefixStart + paragraph.contentLength)
    return paragraph.indentLength + (clamped - paragraph.prefixStart)
}

/** Formatted offset → raw offset, clamped to the trimmed content span. */
internal fun formattedOffsetToRaw(paragraph: NovelFormattedParagraph, formattedOffset: Int): Int {
    if (paragraph.contentLength <= 0) return paragraph.prefixStart
    val contentOffset = (formattedOffset - paragraph.indentLength).coerceIn(0, paragraph.contentLength)
    return paragraph.prefixStart + contentOffset
}

/**
 * Converts a rendered (annotated) character range back to a raw-text selection. A zero-width
 * range (long-press without dragging) falls back to the whole paragraph so the action sheet is
 * still reachable.
 */
internal fun novelSelectionFromRendered(
    raw: String,
    paragraph: NovelFormattedParagraph,
    blockIndex: Int,
    renderedStart: Int,
    renderedEnd: Int,
    bookmarkMarkLength: Int,
): NovelSelection {
    val fStart = (renderedStart - bookmarkMarkLength).coerceAtLeast(0)
    val fEnd = (renderedEnd - bookmarkMarkLength).coerceAtLeast(0)
    var rawStart = formattedOffsetToRaw(paragraph, minOf(fStart, fEnd))
    var rawEnd = formattedOffsetToRaw(paragraph, maxOf(fStart, fEnd))
    if (rawEnd <= rawStart) {
        rawStart = paragraph.prefixStart
        rawEnd = paragraph.prefixStart + paragraph.contentLength
    }
    return NovelSelection(blockIndex, rawStart, rawEnd, novelExcerpt(raw, rawStart, rawEnd, NovelAnnotation.MAX_EXCERPT_LENGTH))
}
