package com.raven.app.core.database.mapper

import com.raven.app.core.database.entity.NovelAnnotationEntity
import com.raven.app.core.database.entity.ReadingSessionEntity
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.SiteId
import java.util.Locale

/** Clamps annotation text to the stored bounds and turns blanks into `null`. */
fun NovelAnnotation.sanitized(): NovelAnnotation = copy(
    chapterId = chapterId.trim(),
    chapterTitle = chapterTitle.trim().take(NovelAnnotation.MAX_CHAPTER_TITLE_LENGTH),
    chapterIndex = chapterIndex.coerceAtLeast(0),
    blockIndex = blockIndex.coerceAtLeast(0),
    startOffset = startOffset.coerceAtLeast(NovelAnnotation.NO_SPAN),
    endOffset = endOffset.coerceAtLeast(NovelAnnotation.NO_SPAN),
    textExcerpt = textExcerpt?.trim()?.take(NovelAnnotation.MAX_EXCERPT_LENGTH)?.takeIf(String::isNotEmpty),
    note = note?.trim()?.take(NovelAnnotation.MAX_NOTE_LENGTH)?.takeIf(String::isNotEmpty),
    color = color?.trim()?.take(NovelAnnotation.MAX_COLOR_LENGTH)?.takeIf(String::isNotEmpty),
    createdAt = createdAt.coerceAtLeast(0L),
    updatedAt = updatedAt.coerceAtLeast(0L),
)

fun NovelAnnotation.toEntity(): NovelAnnotationEntity {
    val clean = sanitized()
    return NovelAnnotationEntity(
        // 0 (the model's "unassigned" sentinel) lets Room auto-generate the row id.
        id = clean.id.coerceAtLeast(NovelAnnotation.ID_UNASSIGNED),
        siteId = clean.siteId.value,
        mediaId = clean.mediaId,
        chapterId = clean.chapterId,
        chapterTitle = clean.chapterTitle,
        chapterIndex = clean.chapterIndex,
        blockIndex = clean.blockIndex,
        startOffset = clean.startOffset,
        endOffset = clean.endOffset,
        textExcerpt = clean.textExcerpt,
        note = clean.note,
        color = clean.color,
        createdAt = clean.createdAt,
        updatedAt = clean.updatedAt,
    )
}

fun NovelAnnotationEntity.toDomain(): NovelAnnotation = NovelAnnotation(
    id = id,
    siteId = SiteId.of(siteId),
    mediaId = mediaId,
    chapterId = chapterId,
    chapterTitle = chapterTitle,
    chapterIndex = chapterIndex,
    blockIndex = blockIndex,
    startOffset = startOffset,
    endOffset = endOffset,
    textExcerpt = textExcerpt,
    note = note,
    color = color,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun ReadingSession.sanitized(): ReadingSession = copy(
    mediaTitle = mediaTitle.trim().take(ReadingSession.MAX_TITLE_LENGTH),
    mediaKind = mediaKind.trim().uppercase(Locale.ROOT).take(32),
    startedAt = startedAt.coerceAtLeast(0L),
    durationMs = durationMs.coerceAtLeast(0L),
    pagesRead = pagesRead.coerceAtLeast(0),
)

fun ReadingSession.toEntity(): ReadingSessionEntity {
    val clean = sanitized()
    return ReadingSessionEntity(
        siteId = clean.siteId.value,
        mediaId = clean.mediaId,
        mediaTitle = clean.mediaTitle,
        mediaKind = clean.mediaKind,
        startedAt = clean.startedAt,
        durationMs = clean.durationMs,
        pagesRead = clean.pagesRead,
    )
}

fun ReadingSessionEntity.toDomain(): ReadingSession = ReadingSession(
    siteId = SiteId.of(siteId),
    mediaId = mediaId,
    mediaKind = mediaKind,
    mediaTitle = mediaTitle,
    startedAt = startedAt,
    durationMs = durationMs,
    pagesRead = pagesRead,
)
