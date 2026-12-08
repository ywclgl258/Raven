package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Novel bookmark / highlight / note anchored to a chapter block (v18).
 *
 * `chapter_id` follows the reading-progress chapter key. `start_offset = -1` marks a bookmark
 * without a character span; highlighted rows store `[start_offset, end_offset)`.
 */
@Entity(
    tableName = "novel_annotations",
    indices = [
        Index(value = ["site_id", "media_id", "chapter_id"]),
        Index(value = ["created_at"], orders = [Index.Order.DESC]),
    ],
)
data class NovelAnnotationEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0L,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "chapter_id") val chapterId: String,
    @ColumnInfo(name = "chapter_title", defaultValue = "''") val chapterTitle: String = "",
    @ColumnInfo(name = "chapter_index", defaultValue = "0") val chapterIndex: Int = 0,
    @ColumnInfo(name = "block_index", defaultValue = "0") val blockIndex: Int = 0,
    @ColumnInfo(name = "start_offset", defaultValue = "-1") val startOffset: Int = -1,
    @ColumnInfo(name = "end_offset", defaultValue = "-1") val endOffset: Int = -1,
    @ColumnInfo(name = "text_excerpt") val textExcerpt: String? = null,
    @ColumnInfo(name = "note") val note: String? = null,
    @ColumnInfo(name = "color") val color: String? = null,
    @ColumnInfo(name = "created_at", defaultValue = "0") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = 0L,
) {
    companion object {
        const val NO_SPAN: Int = -1
        const val MAX_EXCERPT_LENGTH: Int = 500
        const val MAX_NOTE_LENGTH: Int = 1_000
        const val MAX_COLOR_LENGTH: Int = 32
        const val MAX_CHAPTER_TITLE_LENGTH: Int = 512
    }
}
