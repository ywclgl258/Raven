package com.raven.app.core.database.entity

/**
 * Novel bookmark / highlight / note anchored to a chapter block (v18).
 *
 * `chapter_id` follows the reading-progress chapter key. `start_offset = -1` marks a bookmark
 * without a character span; highlighted rows store `[start_offset, end_offset)`.
 */
data class NovelAnnotationEntity(
    val id: Long = 0L,
    val siteId: String,
    val mediaId: String,
    val chapterId: String,
    val chapterTitle: String = "",
    val chapterIndex: Int = 0,
    val blockIndex: Int = 0,
    val startOffset: Int = -1,
    val endOffset: Int = -1,
    val textExcerpt: String? = null,
    val note: String? = null,
    val color: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    companion object {
        const val NO_SPAN: Int = -1
        const val MAX_EXCERPT_LENGTH: Int = 500
        const val MAX_NOTE_LENGTH: Int = 1_000
        const val MAX_COLOR_LENGTH: Int = 32
        const val MAX_CHAPTER_TITLE_LENGTH: Int = 512
    }
}
