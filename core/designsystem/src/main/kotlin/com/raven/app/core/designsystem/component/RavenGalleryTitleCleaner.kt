package com.raven.app.core.designsystem.component

import androidx.compose.runtime.Immutable
import com.raven.app.core.model.MediaItem

/** Cleaned display title and at-most-2-segment metadata line for [RavenGalleryCard]. */
@Immutable
internal data class GalleryCardCaptionText(
    val title: String,
    val metadataLine: String,
)

private val NoiseBracketKeywords = listOf(
    "chinese", "english", "japanese", "korean", "spanish", "russian",
    "中国翻訳", "中国語", "中国语", "中文", "汉化", "漢化", "英訳", "日本語",
    "無修正", "无修正", "uncensored", "decensored", "censored",
    "dl版", "digital", "full color", "カラー化", "全彩", "ai生成", "ai generated",
    "ongoing", "進行中", "进行中", "完結", "完结",
)

private val EventParenPrefixes = listOf(
    "comic1", "comitia", "コミティア", "コミケ", "例大祭", "サンクリ",
    "同人誌", "一般コミック", "成年コミック",
)

/**
 * Purifies noisy comic/doujin/gallery raw titles (`(C104) [Circle (Artist)] Core Title | Alt [Chinese]`)
 * into a clean editorial work title while migrating any extracted creator/circle into [GalleryCardCaptionText.metadataLine].
 * Uses pure O(N) bracket scanning with zero Regex overhead.
 */
internal fun resolveGalleryCardCaption(
    item: MediaItem,
    badgeText: String? = null,
): GalleryCardCaptionText {
    val raw = item.title.trim()
    if (raw.isEmpty()) {
        return GalleryCardCaptionText(title = "", metadataLine = buildGalleryMetadata(item, null, badgeText))
    }
    val (cursor, extractedCreator) = scanLeadingPrefixTokens(raw)
    val endExclusive = trimTrailingNoiseBrackets(raw, cursor)
    val sliced = raw.substring(cursor, endExclusive).trim()
    val resolvedTitle = selectPrimaryPipeTitle(sliced).ifBlank { raw }
    return GalleryCardCaptionText(
        title = resolvedTitle,
        metadataLine = buildGalleryMetadata(item, extractedCreator, badgeText),
    )
}

private fun scanLeadingPrefixTokens(raw: String): Pair<Int, String?> {
    var cursor = 0
    var extractedCreator: String? = null
    while (cursor < raw.length) {
        while (cursor < raw.length && raw[cursor].isWhitespace()) cursor++
        if (cursor >= raw.length) break
        val step = consumeOneLeadingToken(raw, cursor, extractedCreator != null) ?: break
        cursor = step.first
        if (step.second != null) extractedCreator = step.second
    }
    return cursor to extractedCreator
}

private fun consumeOneLeadingToken(raw: String, cursor: Int, hasCreator: Boolean): Pair<Int, String?>? {
    val ch = raw[cursor]
    if (ch == '(' || ch == '（') {
        val end = findMatchingBracket(raw, cursor, ch, if (ch == '(') ')' else '）')
        if (end < 0 || end + 1 >= raw.length) return null
        return if (isEventTag(raw.substring(cursor + 1, end).trim())) (end + 1) to null else null
    }
    if (ch == '[' || ch == '【') {
        val end = findMatchingBracket(raw, cursor, ch, if (ch == '[') ']' else '】')
        if (end < 0 || end + 1 >= raw.length) return null
        val inner = raw.substring(cursor + 1, end).trim()
        if (inner.isEmpty() || isNoiseBracketTag(inner)) return (end + 1) to null
        return if (!hasCreator) (end + 1) to inner else null
    }
    return null
}

private fun trimTrailingNoiseBrackets(raw: String, minCursor: Int): Int {
    var endExclusive = raw.length
    while (endExclusive > minCursor) {
        while (endExclusive > minCursor && raw[endExclusive - 1].isWhitespace()) endExclusive--
        if (endExclusive <= minCursor) break
        val last = raw[endExclusive - 1]
        if (last != ']' && last != '】') break
        val openChar = if (last == ']') '[' else '【'
        val start = findReverseMatchingBracket(raw, minCursor, endExclusive - 1, openChar, last)
        if (start <= minCursor) break
        endExclusive = start
    }
    return endExclusive
}

private fun buildGalleryMetadata(
    item: MediaItem,
    extractedCreator: String?,
    badgeText: String?,
): String {
    val authorName = item.author?.name?.trim()?.takeIf { it.isNotEmpty() } ?: extractedCreator
    val badgeLower = badgeText?.trim()?.lowercase()
    return buildList {
        authorName?.let { add(it) }
        val views = RavenFormatters.formatCount(item.views)
        if (views.isNotEmpty()) add("$views 次")
        item.dateLabel?.let(::compactMediaDateLabel)?.takeIf { it.isNotEmpty() }?.let { add(it) }
        item.language?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() != badgeLower }?.let { add(it) }
    }.take(2).joinToString(" · ")
}

private fun selectPrimaryPipeTitle(text: String): String {
    val pipeIdx = text.indexOf('|')
    if (pipeIdx <= 0 || pipeIdx >= text.length - 1) return text
    val left = text.substring(0, pipeIdx).trim()
    val right = text.substring(pipeIdx + 1).trim()
    if (left.isEmpty() || right.isEmpty()) return text
    val leftHasCjk = left.any(::isCjkChar)
    val rightHasCjk = right.any(::isCjkChar)
    return if (!leftHasCjk && rightHasCjk) right else left
}

private fun isCjkChar(c: Char): Boolean = c.code in 0x4E00..0x9FFF || c.code in 0x3040..0x30FF

private fun isEventTag(token: String): Boolean {
    if (token.isEmpty()) return false
    val lower = token.lowercase()
    if ((lower.startsWith("c") || lower.startsWith("sc")) && lower.dropWhile { it.isLetter() }.all { it.isDigit() } && lower.any { it.isDigit() }) {
        return true
    }
    return EventParenPrefixes.any { lower.startsWith(it) }
}

private fun isNoiseBracketTag(token: String): Boolean {
    val lower = token.lowercase()
    if (NoiseBracketKeywords.any { lower.contains(it) }) return true
    if (lower.endsWith("汉化") || lower.endsWith("漢化") || lower.endsWith("汉化组") || lower.endsWith("漢化組") || lower.endsWith("scans")) {
        return true
    }
    return false
}

private fun findMatchingBracket(text: String, start: Int, open: Char, close: Char): Int {
    var depth = 0
    for (i in start until text.length) {
        when (text[i]) {
            open -> depth++
            close -> {
                depth--
                if (depth == 0) return i
            }
        }
    }
    return -1
}

private fun findReverseMatchingBracket(text: String, minIndex: Int, end: Int, open: Char, close: Char): Int {
    var depth = 0
    for (i in end downTo minIndex) {
        when (text[i]) {
            close -> depth++
            open -> {
                depth--
                if (depth == 0) return i
            }
        }
    }
    return -1
}
