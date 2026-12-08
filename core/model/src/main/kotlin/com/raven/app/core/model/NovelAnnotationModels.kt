package com.raven.app.core.model

import kotlinx.serialization.Serializable

/**
 * Novel bookmark / highlight / note anchored to a chapter block.
 *
 * `chapterId` follows the reading-progress chapter key (chapter URL or site chapter id).
 * `startOffset = -1` marks a chapter/block bookmark with no character span.
 */
@Serializable
data class NovelAnnotation(
    val id: Long = 0L,
    val siteId: SiteId,
    val mediaId: String,
    val chapterId: String,
    val chapterTitle: String = "",
    val chapterIndex: Int = 0,
    val blockIndex: Int = 0,
    val startOffset: Int = NO_SPAN,
    val endOffset: Int = NO_SPAN,
    val textExcerpt: String? = null,
    val note: String? = null,
    val color: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    companion object {
        const val ID_UNASSIGNED: Long = 0L
        /** `0` on insert lets Room auto-generate; a positive id updates that row. */
        const val NO_SPAN: Int = -1
        const val MAX_EXCERPT_LENGTH: Int = 500
        const val MAX_NOTE_LENGTH: Int = 1_000
        const val MAX_COLOR_LENGTH: Int = 32
        const val MAX_CHAPTER_ID_LENGTH: Int = 2_048
        const val MAX_CHAPTER_TITLE_LENGTH: Int = 512
    }
}
