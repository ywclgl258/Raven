package com.raven.app.core.security

import com.raven.app.core.model.SiteId

/**
 * Thrown when a native or legacy backup payload violates schema, bounds, host ownership,
 * local URI format, or credential-exclusion invariants.
 */
class BackupValidationException(
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)

/**
 * Structured preview returned by [BackupValidator] and [BackupCodec.decode] before any
 * database mutation occurs.
 */
data class BackupSummary(
    val schemaVersion: Int,
    val exportedAt: Long,
    val appVersion: String,
    val watchProgressCount: Int,
    val readingProgressCount: Int,
    val favoritesCount: Int,
    val shelvesCount: Int,
    val shelfItemsCount: Int,
    val smartShelvesCount: Int,
    val pageBookmarksCount: Int,
    val timeBookmarksCount: Int,
    val imageFavoritesCount: Int,
    val tagSubscriptionsCount: Int,
    val seriesFollowsCount: Int = 0,
    val savedSearchesCount: Int,
    val updateInboxCount: Int,
    val blockedTermsCount: Int,
    val searchHistoryCount: Int,
    val siteIdsPresent: Set<SiteId>,
    val retiredSiteIdsPresent: Set<SiteId>,
    val customTagTranslationsCount: Int = 0,
) {
    val totalHistoryCount: Int get() = watchProgressCount + readingProgressCount
    val totalBookmarksCount: Int get() = pageBookmarksCount + timeBookmarksCount

    fun toDisplayText(): String = buildString {
        append("收藏 $favoritesCount 项 · 订阅 $tagSubscriptionsCount 项")
        append("\n观看 / 阅读记录 $totalHistoryCount 项")
        append("\n片单 $shelvesCount 个（$shelfItemsCount 项） · 书签 $totalBookmarksCount 个")
        if (imageFavoritesCount > 0 || savedSearchesCount > 0) {
            append("\n单图收藏 $imageFavoritesCount 张 · 保存的搜索 $savedSearchesCount 个")
        }
        if (customTagTranslationsCount > 0) {
            append("\n自定义标签译名 $customTagTranslationsCount 条")
        }
        if (retiredSiteIdsPresent.isNotEmpty()) {
            append("\n包含已退役站点历史记录：${retiredSiteIdsPresent.joinToString(", ") { it.value }}")
        }
    }
}
