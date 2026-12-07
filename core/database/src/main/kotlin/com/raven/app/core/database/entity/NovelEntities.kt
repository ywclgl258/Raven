package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * Per-book novel reading preferences. Rows are written only when the user overrides a value;
 * resolution falls back per-book -> site default (`media_id = ''`) -> global (`site_id = '*'`).
 */
@Entity(
    tableName = "novel_preferences",
    primaryKeys = ["site_id", "media_id"],
    indices = [
        Index(value = ["site_id"]),
    ],
)
data class NovelPreferencesEntity(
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
    @ColumnInfo(name = "brightness_percent", defaultValue = "100") val brightnessPercent: Int = 100,
    @ColumnInfo(name = "auto_scroll_speed_dp", defaultValue = "0") val autoScrollSpeedDp: Int = 0,
) {
    companion object {
        const val GLOBAL_SITE_ID: String = "*"
        const val SITE_DEFAULT_MEDIA_ID: String = ""
    }
}
