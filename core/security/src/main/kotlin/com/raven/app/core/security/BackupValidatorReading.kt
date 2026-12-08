package com.raven.app.core.security

import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.ReadingSession

/** v18 novel annotations + reading-time sessions. Text is already clamped by the writer. */

internal fun BackupValidationContext.validateNovelAnnotations(items: List<NovelAnnotation>) {
    checkRule(items.size <= BackupValidator.MAX_NOVEL_ANNOTATIONS) {
        "小说书签/笔记超过上限 (${BackupValidator.MAX_NOVEL_ANNOTATIONS})"
    }
    for (annotation in items) {
        validateSite(annotation.siteId)
        checkRule(annotation.mediaId.isNotBlank() && annotation.mediaId.length <= BackupValidator.MAX_ID_LENGTH) {
            "小说书签作品 ID 无效"
        }
        checkRule(annotation.chapterId.isNotBlank() && annotation.chapterId.length <= BackupValidator.MAX_ID_LENGTH) {
            "小说书签章节 ID 无效"
        }
        checkRule(annotation.chapterTitle.length <= NovelAnnotation.MAX_CHAPTER_TITLE_LENGTH) { "小说书签章节标题过长" }
        checkRule(annotation.chapterIndex >= 0 && annotation.blockIndex >= 0) { "小说书签位置无效" }
        checkRule(annotation.startOffset >= NovelAnnotation.NO_SPAN) { "小说书签起点无效" }
        checkRule(annotation.endOffset >= NovelAnnotation.NO_SPAN) { "小说书签终点无效" }
        checkRule((annotation.textExcerpt?.length ?: 0) <= NovelAnnotation.MAX_EXCERPT_LENGTH) { "小说书签摘录过长" }
        checkRule((annotation.note?.length ?: 0) <= NovelAnnotation.MAX_NOTE_LENGTH) { "小说笔记过长" }
        checkRule((annotation.color?.length ?: 0) <= NovelAnnotation.MAX_COLOR_LENGTH) { "小说书签颜色无效" }
        checkRule(annotation.createdAt >= 0L && annotation.updatedAt >= 0L) { "小说书签时间戳无效" }
    }
}

internal fun BackupValidationContext.validateReadingSessions(items: List<ReadingSession>) {
    checkRule(items.size <= BackupValidator.MAX_READING_SESSIONS) {
        "阅读时长记录超过上限 (${BackupValidator.MAX_READING_SESSIONS})"
    }
    val sessionKinds = setOf("COMIC", "SERIAL_COMIC", "NOVEL")
    for (session in items) {
        validateSite(session.siteId)
        checkRule(session.mediaId.isNotBlank() && session.mediaId.length <= BackupValidator.MAX_ID_LENGTH) {
            "阅读时长作品 ID 无效"
        }
        checkRule(session.mediaKind in sessionKinds) { "阅读时长类别无效：${session.mediaKind}" }
        checkRule(session.mediaTitle.length <= ReadingSession.MAX_TITLE_LENGTH) { "阅读时长标题过长" }
        checkRule(session.startedAt >= 0L && session.durationMs >= 0L && session.pagesRead >= 0) {
            "阅读时长记录数值无效"
        }
    }
}
