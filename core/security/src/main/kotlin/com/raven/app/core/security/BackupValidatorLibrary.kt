package com.raven.app.core.security

import com.raven.app.core.model.BlockedTerm
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.PlayerGestureLimits
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.TagTranslationEntry

/** Tag subscription / series follow / saved search / inbox / settings-adjacent collection rules. */

internal fun BackupValidationContext.validateSubscriptions(items: List<TagSubscription>) {
    val countBySite = HashMap<SiteId, Int>()
    for (sub in items) {
        validateSite(sub.siteId)
        val count = (countBySite[sub.siteId] ?: 0) + 1
        checkRule(count <= BackupValidator.MAX_SUBSCRIPTIONS_PER_SITE) {
            "站点 ${sub.siteId.value} 订阅超过上限 (${BackupValidator.MAX_SUBSCRIPTIONS_PER_SITE})"
        }
        countBySite[sub.siteId] = count
        checkRule(sub.slug.isNotBlank() && sub.slug.length <= BackupValidator.MAX_ID_LENGTH) { "订阅标签 slug 无效" }
        validateSiteUrl(sub.url, sub.siteId, allowBlank = true, allowRelative = true)
    }
}

internal fun BackupValidationContext.validateSeriesFollows(items: List<SeriesFollow>) {
    val countBySite = HashMap<SiteId, Int>()
    for (follow in items) {
        validateSite(follow.siteId)
        val count = (countBySite[follow.siteId] ?: 0) + 1
        checkRule(count <= BackupValidator.MAX_SUBSCRIPTIONS_PER_SITE) {
            "站点 ${follow.siteId.value} 追更超过上限 (${BackupValidator.MAX_SUBSCRIPTIONS_PER_SITE})"
        }
        countBySite[follow.siteId] = count
        checkRule(follow.seriesId.isNotBlank() && follow.seriesId.length <= BackupValidator.MAX_ID_LENGTH) { "追更作品 ID 无效" }
        checkRule(follow.title.length <= BackupValidator.MAX_TEXT_LENGTH) { "追更标题过长" }
        validateSiteUrl(follow.url, follow.siteId, allowBlank = true, allowRelative = true)
        validateSiteUrl(follow.coverUrl, follow.siteId, allowBlank = true, allowRelative = true)
        checkRule(follow.seenChapterIds.size <= BackupValidator.MAX_INBOX_ITEMS) { "已见章节列表超过上限" }
        for (chapterId in follow.seenChapterIds) {
            checkRule(chapterId.isNotBlank() && chapterId.length <= BackupValidator.MAX_ID_LENGTH) { "已见章节 ID 无效" }
        }
    }
}

internal fun BackupValidationContext.validateSavedSearches(items: List<SavedSearch>) {
    checkRule(items.size <= BackupValidator.MAX_SAVED_SEARCHES) { "保存的搜索超过上限 (${BackupValidator.MAX_SAVED_SEARCHES})" }
    val ids = HashSet<String>(items.size)
    for (search in items) {
        checkRule(search.id.isNotBlank() && search.id.length <= BackupValidator.MAX_ID_LENGTH) { "保存的搜索 ID 无效" }
        checkRule(ids.add(search.id)) { "备份包含重复搜索 ID：${search.id}" }
        checkRule(search.name.length in 1..BackupValidator.MAX_NAME_LENGTH) { "保存的搜索名称无效" }
        checkRule(search.query.length <= BackupValidator.MAX_ID_LENGTH) { "搜索关键词过长" }
        checkRule(search.siteIds.isNotEmpty() && search.siteIds.distinct().size == search.siteIds.size) {
            "保存的搜索来源列表无效"
        }
        for (siteId in search.siteIds) {
            checkRule(!siteId.isLocal) { "保存的搜索不能包含本地源" }
            validateSite(siteId)
        }
        validateFilters(search.filters)
    }
}

internal fun BackupValidationContext.validateBlockedTerms(items: List<BlockedTerm>) {
    // Allows SiteId.GLOBAL "*" in addition to live/local/retired sites.
    val countBySite = HashMap<SiteId, Int>()
    for (term in items) {
        if (!term.siteId.isGlobal) {
            validateSite(term.siteId)
        }
        val count = (countBySite[term.siteId] ?: 0) + 1
        checkRule(count <= BackupValidator.MAX_BLOCKED_PER_SITE) {
            "站点 ${term.siteId.value} 屏蔽词超过上限 (${BackupValidator.MAX_BLOCKED_PER_SITE})"
        }
        countBySite[term.siteId] = count
        checkRule(term.term.length in 1..BackupValidator.MAX_ID_LENGTH) { "屏蔽词长度无效" }
    }
}

internal fun BackupValidationContext.validateSearchHistory(items: List<SearchHistoryEntry>) {
    // Cross-site searches are recorded under SiteId.GLOBAL "*", exactly like global blocked terms;
    // every other record type stays restricted to real sites.
    val countBySite = HashMap<SiteId, Int>()
    for (entry in items) {
        if (!entry.siteId.isGlobal) {
            validateSite(entry.siteId)
        }
        val count = (countBySite[entry.siteId] ?: 0) + 1
        checkRule(count <= BackupValidator.MAX_SEARCH_HISTORY_PER_SITE) {
            "站点 ${entry.siteId.value} 搜索历史超过上限 (${BackupValidator.MAX_SEARCH_HISTORY_PER_SITE})"
        }
        countBySite[entry.siteId] = count
        checkRule(entry.query.length <= BackupValidator.MAX_ID_LENGTH) { "搜索历史词过长" }
    }
}

internal fun BackupValidationContext.validatePlaybackPreferences(items: List<PlaybackPreferences>) {
    for (pref in items) {
        pref.siteId?.let(::validateSite)
        checkRule(pref.defaultSpeed in 0.25f..3.0f) { "默认播放倍速超出范围：${pref.defaultSpeed}" }
        checkRule(pref.longPressSpeed in 1.0f..4.0f) { "长按倍速超出范围：${pref.longPressSpeed}" }
        checkRule(pref.seekStepSeconds in 1..120) { "快进步长超出范围：${pref.seekStepSeconds}" }
        checkRule(pref.gestureSensitivitySeconds in PlayerGestureLimits.MIN..PlayerGestureLimits.MAX) {
            "手势灵敏度超出范围：${pref.gestureSensitivitySeconds}"
        }
    }
}

internal fun BackupValidationContext.validateReaderPreferences(items: List<ReaderPreferences>) {
    for (pref in items) {
        pref.siteId?.let(::validateSite)
        checkRule(pref.cropPercent in 0..20) { "裁边比例超出范围：${pref.cropPercent}" }
        checkRule(pref.brightnessPercent in -1..100) { "阅读亮度超出范围：${pref.brightnessPercent}" }
    }
}

internal fun BackupValidationContext.validateCustomTags(items: List<TagTranslationEntry>) {
    checkRule(items.size <= BackupValidator.MAX_CUSTOM_TAG_TRANSLATIONS) {
        "自定义标签词条超过上限 (${BackupValidator.MAX_CUSTOM_TAG_TRANSLATIONS})"
    }
    for (entry in items) {
        checkRule(entry.namespace.length <= BackupValidator.MAX_NAMESPACE_LENGTH) { "自定义标签命名空间过长" }
        checkRule(entry.rawSlug.isNotBlank() && entry.rawSlug.length <= BackupValidator.MAX_TAG_LENGTH) {
            "自定义标签英文词条无效"
        }
        checkRule(entry.chineseName.isNotBlank() && entry.chineseName.length <= BackupValidator.MAX_TAG_LENGTH) {
            "自定义标签中文译名无效"
        }
        checkRule(entry.intro.length <= BackupValidator.MAX_ID_LENGTH) { "自定义标签说明过长" }
        checkRule(entry.updatedAt >= 0L) { "自定义标签时间戳无效" }
    }
}
