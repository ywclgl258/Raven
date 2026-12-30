package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "novel_preferences",
    primaryKeys = ["site_id", "media_id"],
    indices = [
        Index(value = ["site_id"]),
    ],
)
data class RoomNovelPreferencesEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "font_size_sp") val fontSizeSp: Int,
    @ColumnInfo(name = "line_height") val lineHeight: Float,
    @ColumnInfo(name = "paragraph_spacing_dp") val paragraphSpacingDp: Int,
    @ColumnInfo(name = "paragraph_indent_chars") val paragraphIndentChars: Int,
    @ColumnInfo(name = "horizontal_margin_dp") val horizontalMarginDp: Int,
    @ColumnInfo(name = "reading_direction") val readingDirection: String,
    @ColumnInfo(name = "theme_id") val themeId: String,
    @ColumnInfo(name = "keep_screen_on") val keepScreenOn: Boolean,
    @ColumnInfo(name = "brightness_percent", defaultValue = "100") val brightnessPercent: Int,
    @ColumnInfo(name = "auto_scroll_speed_dp", defaultValue = "0") val autoScrollSpeedDp: Int,
) {
    fun toRecord() = NovelPreferencesEntity(
        siteId = siteId,
        mediaId = mediaId,
        fontSizeSp = fontSizeSp,
        lineHeight = lineHeight,
        paragraphSpacingDp = paragraphSpacingDp,
        paragraphIndentChars = paragraphIndentChars,
        horizontalMarginDp = horizontalMarginDp,
        readingDirection = readingDirection,
        themeId = themeId,
        keepScreenOn = keepScreenOn,
        brightnessPercent = brightnessPercent,
        autoScrollSpeedDp = autoScrollSpeedDp,
    )
}

internal fun NovelPreferencesEntity.toRoomRow() = RoomNovelPreferencesEntity(
    siteId = siteId,
    mediaId = mediaId,
    fontSizeSp = fontSizeSp,
    lineHeight = lineHeight,
    paragraphSpacingDp = paragraphSpacingDp,
    paragraphIndentChars = paragraphIndentChars,
    horizontalMarginDp = horizontalMarginDp,
    readingDirection = readingDirection,
    themeId = themeId,
    keepScreenOn = keepScreenOn,
    brightnessPercent = brightnessPercent,
    autoScrollSpeedDp = autoScrollSpeedDp,
)
