package com.raven.app.feature.reader.novel

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.raven.app.core.model.NovelAnnotation

/** Appended before the indent when the paragraph carries a bookmark, so it renders on its own line. */
internal const val NOVEL_BOOKMARK_MARK: String = "▍ "

/**
 * Builds the rendered paragraph text for one block: highlight spans, a bookmark mark, and the
 * active long-press selection. Annotation offsets are raw-text offsets and get remapped onto the
 * formatted (indent-prefixed) text; the bookmark mark shifts every span by its length.
 */
internal fun buildNovelParagraph(
    paragraph: NovelFormattedParagraph,
    annotations: List<NovelAnnotation>,
    highlightColor: (NovelAnnotation) -> Color,
    selection: NovelSelection?,
    selectionColor: Color,
): AnnotatedString {
    if (paragraph.text.isEmpty()) return AnnotatedString("")
    val bookmarked = annotations.any { it.isBookmark() }
    val shift = if (bookmarked) NOVEL_BOOKMARK_MARK.length else 0
    val spans = mutableListOf<Pair<Int, Int>>()
    annotations.filterNot { it.isBookmark() }.forEach { annotation ->
        val start = shift + rawOffsetToFormatted(paragraph, annotation.startOffset)
        val end = shift + rawOffsetToFormatted(paragraph, annotation.endOffset)
        if (end > start) spans += start to end
    }
    if (selection != null) {
        val start = shift + rawOffsetToFormatted(paragraph, selection.startOffset)
        val end = shift + rawOffsetToFormatted(paragraph, selection.endOffset)
        if (end > start) spans += start to end
    }
    return buildAnnotatedString {
        if (bookmarked) append(NOVEL_BOOKMARK_MARK)
        append(paragraph.text)
        annotations.filterNot { it.isBookmark() }.forEachIndexed { index, annotation ->
            val (start, end) = spans[index]
            addStyle(SpanStyle(background = highlightColor(annotation)), start, end)
        }
        val selectionSpan = spans.getOrNull(annotations.count { !it.isBookmark() })
        if (selectionSpan != null) addStyle(SpanStyle(background = selectionColor), selectionSpan.first, selectionSpan.second)
    }
}

/** Short excerpt captured on save, with a leading ellipsis when the span starts mid-paragraph. */
internal fun novelExcerpt(raw: String, startOffset: Int, endOffset: Int, limit: Int): String {
    val start = startOffset.coerceIn(0, raw.length)
    val end = endOffset.coerceIn(start, raw.length)
    val slice = raw.substring(start, end).trim().take(limit)
    return if (start > 0 && slice.isNotEmpty()) "…$slice" else slice
}

/**
 * Same as [buildNovelParagraph] but for one paginated slice of the paragraph. [sliceOffset] is the
 * slice's start inside the formatted paragraph; spans are clipped and shifted into slice space.
 */
internal fun buildNovelSliceParagraph(
    sliceText: String,
    sliceOffset: Int,
    paragraph: NovelFormattedParagraph,
    annotations: List<NovelAnnotation>,
    highlightColor: (NovelAnnotation) -> Color,
    selection: NovelSelection?,
    selectionColor: Color,
): AnnotatedString {
    if (sliceText.isEmpty()) return AnnotatedString("")
    val sliceEnd = sliceOffset + sliceText.length
    val spans = mutableListOf<Triple<Int, Int, Color>>()
    annotations.filterNot { it.isBookmark() }.forEach { annotation ->
        val start = rawOffsetToFormatted(paragraph, annotation.startOffset).coerceAtLeast(sliceOffset)
        val end = rawOffsetToFormatted(paragraph, annotation.endOffset).coerceAtMost(sliceEnd)
        if (end > start) spans += Triple(start - sliceOffset, end - sliceOffset, highlightColor(annotation))
    }
    if (selection != null) {
        val start = rawOffsetToFormatted(paragraph, selection.startOffset).coerceAtLeast(sliceOffset)
        val end = rawOffsetToFormatted(paragraph, selection.endOffset).coerceAtMost(sliceEnd)
        if (end > start) spans += Triple(start - sliceOffset, end - sliceOffset, selectionColor)
    }
    return buildAnnotatedString {
        append(sliceText)
        spans.forEach { (start, end, color) -> addStyle(SpanStyle(background = color), start, end) }
    }
}
