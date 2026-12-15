package com.raven.app.feature.browse

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.SearchScope

private val feedSortLabels = mapOf(
    FeedSort.DEFAULT to "默认",
    FeedSort.RELEVANCE to "相关度",
    FeedSort.NEWEST to "最新",
    FeedSort.OLDEST to "最旧",
    FeedSort.VIEWS to "最多播放",
    FeedSort.VIEWS_TODAY to "今日热门",
    FeedSort.VIEWS_WEEK to "本周热门",
    FeedSort.VIEWS_MONTH to "本月热门",
    FeedSort.LIKES to "最多赞",
    FeedSort.POPULAR to "最热门",
    FeedSort.TRENDING to "趋势飙升",
    FeedSort.RATING to "最高评分",
    FeedSort.DURATION to "最长时长",
    FeedSort.RANDOM to "随机",
)

private val searchScopeLabels = mapOf(
    SearchScope.ALL to "全部",
    SearchScope.TAG to "标签",
    SearchScope.AUTHOR to "作者",
    SearchScope.CHARACTER to "角色",
)

private val mediaKindLabels = mapOf(
    MediaKind.VIDEO to "视频",
    MediaKind.COMIC to "漫画",
    MediaKind.SERIAL_COMIC to "连载漫画",
    MediaKind.PHOTO to "写真",
    MediaKind.AUDIO to "音声",
    MediaKind.NOVEL to "轻小说",
)

private val readerModeLabels = mapOf(
    ReaderMode.STRIP to "条漫下拉",
    ReaderMode.LTR to "从左到右",
    ReaderMode.RTL to "从右到左",
    ReaderMode.SPREAD to "双页跨页",
)

fun FeedSort.displayLabel(mediaKind: MediaKind? = null): String =
    if (this == FeedSort.VIEWS && mediaKind?.isGallery == true) "最多浏览" else feedSortLabels.getValue(this)

fun SearchScope.displayLabel(): String = searchScopeLabels.getValue(this)

fun MediaKind.displayLabel(): String = mediaKindLabels.getValue(this)

fun ReaderMode.displayLabel(): String = readerModeLabels.getValue(this)

private val directoryHints = mapOf(
    SearchScope.ALL to "查 Coser 名录",
    SearchScope.AUTHOR to "查作者作品",
    SearchScope.CHARACTER to "查角色作品",
)

internal fun SearchUiState.scopeLabel(value: SearchScope = scope): String =
    if (activeSite?.primaryKind == MediaKind.AUDIO && value == SearchScope.AUTHOR) "声优 / 社团"
    else value.displayLabel()

internal val SearchUiState.queryHint: String?
    get() = when {
        searchesPeople -> directoryHints[scope]
        activeSite?.primaryKind == MediaKind.AUDIO && scope == SearchScope.AUTHOR -> "声优 va:姓名 或社团 circle:名称"
        else -> null
    }

private val readingLanguages = mapOf(
    ComicLanguage.CHINESE to "中文",
    ComicLanguage.JAPANESE to "日语",
    ComicLanguage.CHINESE_AND_JAPANESE to "中日双语",
)

internal fun AdvancedSearchFilters.pageSummary(language: ComicLanguage): String? {
    val range = when {
        minPages != null && maxPages != null -> "$minPages–$maxPages 页"
        minPages != null -> "至少 $minPages 页"
        else -> maxPages?.let { "至多 $it 页" } ?: return null
    }
    return listOfNotNull(readingLanguages[language], range).joinToString(" · ")
}
