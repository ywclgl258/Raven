package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "novel_annotations",
    indices = [
        Index(value = ["site_id", "media_id", "chapter_id"]),
        Index(value = ["created_at"], orders = [Index.Order.DESC]),
    ],
)
data class RoomNovelAnnotationEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "chapter_id") val chapterId: String,
    @ColumnInfo(name = "chapter_title", defaultValue = "''") val chapterTitle: String,
    @ColumnInfo(name = "chapter_index", defaultValue = "0") val chapterIndex: Int,
    @ColumnInfo(name = "block_index", defaultValue = "0") val blockIndex: Int,
    @ColumnInfo(name = "start_offset", defaultValue = "-1") val startOffset: Int,
    @ColumnInfo(name = "end_offset", defaultValue = "-1") val endOffset: Int,
    @ColumnInfo(name = "text_excerpt") val textExcerpt: String?,
    @ColumnInfo(name = "note") val note: String?,
    @ColumnInfo(name = "color") val color: String?,
    @ColumnInfo(name = "created_at", defaultValue = "0") val createdAt: Long,
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long,
) {
    fun toRecord() = NovelAnnotationEntity(
        id = id,
        siteId = siteId,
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
}

internal fun NovelAnnotationEntity.toRoomRow() = RoomNovelAnnotationEntity(
    id = id,
    siteId = siteId,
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
