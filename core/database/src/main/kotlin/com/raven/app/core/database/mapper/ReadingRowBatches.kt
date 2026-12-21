package com.raven.app.core.database.mapper

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.entity.NovelAnnotationEntity
import com.raven.app.core.database.entity.ReadingSessionEntity
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.ReadingSession

// Keep the actual note, highlight and title in the caller. The planner receives
// only UTF-16 ranges, so it can truncate before allocating the final substrings.
private fun RustParsers.Packet.trimmedSpan(value: String?) {
    val raw = value.orEmpty()
    val first = raw.indexOfFirst { !it.isWhitespace() }
    if (first < 0) {
        int(0)
        int(0)
    } else {
        int(first)
        int(raw.indexOfLast { !it.isWhitespace() } + 1)
    }
}

private fun RustParsers.Frame.slice(value: String?): String? {
    val start = int()
    val end = int()
    val raw = value.orEmpty()
    require(start in 0..end && end <= raw.length)
    return if (start == end) null else raw.substring(start, end)
}

internal fun List<NovelAnnotation>.annotationRows(): List<NovelAnnotationEntity> {
    if (isEmpty()) return emptyList()
    val rows = this
    return RustParsers.request(84, {
        int(NovelAnnotation.MAX_CHAPTER_TITLE_LENGTH)
        int(NovelAnnotation.MAX_EXCERPT_LENGTH)
        int(NovelAnnotation.MAX_NOTE_LENGTH)
        int(NovelAnnotation.MAX_COLOR_LENGTH)
        int(rows.size)
        for (row in rows) {
            long(row.id)
            int(row.chapterIndex)
            int(row.blockIndex)
            int(row.startOffset)
            int(row.endOffset)
            long(row.createdAt)
            long(row.updatedAt)
            trimmedSpan(row.chapterTitle)
            trimmedSpan(row.textExcerpt)
            trimmedSpan(row.note)
            trimmedSpan(row.color)
        }
    }) {
        rows.map { row ->
            NovelAnnotationEntity(
                id = long(),
                siteId = row.siteId.value,
                mediaId = row.mediaId,
                chapterId = row.chapterId.trim(),
                chapterIndex = int(),
                blockIndex = int(),
                startOffset = int(),
                endOffset = int(),
                createdAt = long(),
                updatedAt = long(),
                chapterTitle = slice(row.chapterTitle).orEmpty(),
                textExcerpt = slice(row.textExcerpt),
                note = slice(row.note),
                color = slice(row.color),
            )
        }
    } ?: rows.map { it.toEntity() }
}

internal fun List<ReadingSession>.sessionRows(): List<ReadingSessionEntity> {
    if (isEmpty()) return emptyList()
    val rows = this
    return RustParsers.request(85, {
        int(ReadingSession.MAX_TITLE_LENGTH)
        int(rows.size)
        for (row in rows) {
            trimmedSpan(row.mediaTitle)
            text(row.mediaKind.trim())
            long(row.startedAt)
            long(row.durationMs)
            int(row.pagesRead)
        }
    }) {
        rows.map { row ->
            ReadingSessionEntity(
                siteId = row.siteId.value,
                mediaId = row.mediaId,
                mediaTitle = slice(row.mediaTitle).orEmpty(),
                mediaKind = text(),
                startedAt = long(),
                durationMs = long(),
                pagesRead = int(),
            )
        }
    } ?: rows.map { it.toEntity() }
}
