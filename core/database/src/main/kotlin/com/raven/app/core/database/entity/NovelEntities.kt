package com.raven.app.core.database.entity

/**
 * Per-book novel reading preferences. Rows are written only when the user overrides a value;
 * resolution falls back per-book -> site default (`media_id = ''`) -> global (`site_id = '*'`).
 */
data class NovelPreferencesEntity(
    val siteId: String,
    val mediaId: String,
    val fontSizeSp: Int,
    val lineHeight: Float,
    val paragraphSpacingDp: Int,
    val paragraphIndentChars: Int,
    val horizontalMarginDp: Int,
    val readingDirection: String,
    val themeId: String,
    val keepScreenOn: Boolean,
    val brightnessPercent: Int = 100,
    val autoScrollSpeedDp: Int = 0,
) {
    companion object {
        const val GLOBAL_SITE_ID: String = "*"
        const val SITE_DEFAULT_MEDIA_ID: String = ""
    }
}
