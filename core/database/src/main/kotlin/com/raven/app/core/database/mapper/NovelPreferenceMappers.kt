package com.raven.app.core.database.mapper

import com.raven.app.core.database.entity.NovelPreferencesEntity
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.model.SiteId

fun NovelTypographySettings.toNovelEntity(
    siteId: String = NovelPreferencesEntity.GLOBAL_SITE_ID,
    mediaId: String = NovelPreferencesEntity.SITE_DEFAULT_MEDIA_ID,
): NovelPreferencesEntity = NovelPreferencesEntity(
    siteId = siteId,
    mediaId = mediaId,
    fontSizeSp = fontSizeSp,
    lineHeight = lineHeight,
    paragraphSpacingDp = paragraphSpacingDp,
    paragraphIndentChars = paragraphIndentChars,
    horizontalMarginDp = horizontalMarginDp,
    readingDirection = readingDirection.name,
    themeId = themeId,
    keepScreenOn = keepScreenOn,
    brightnessPercent = brightnessPercent,
    autoScrollSpeedDp = autoScrollSpeedDp,
)

fun NovelPreferencesEntity.toNovelTypography(): NovelTypographySettings = NovelTypographySettings(
    fontSizeSp = fontSizeSp,
    lineHeight = lineHeight,
    paragraphSpacingDp = paragraphSpacingDp,
    paragraphIndentChars = paragraphIndentChars,
    horizontalMarginDp = horizontalMarginDp,
    readingDirection = NovelReadingDirection.entries
        .firstOrNull { it.name == readingDirection } ?: NovelReadingDirection.SCROLL,
    themeId = themeId,
    keepScreenOn = keepScreenOn,
    brightnessPercent = brightnessPercent,
    autoScrollSpeedDp = autoScrollSpeedDp,
).sanitized()

/** Applies a site/book override on top of a resolved base (nullable fields fall through). */
fun NovelTypographySettings.withNovelOverride(override: NovelPreferencesEntity?): NovelTypographySettings {
    if (override == null) return this
    val row = override.toNovelTypography()
    return row
}

internal fun novelSiteKey(siteId: String): String = SiteId(siteId).value
