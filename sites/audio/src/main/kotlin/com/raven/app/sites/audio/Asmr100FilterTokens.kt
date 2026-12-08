package com.raven.app.sites.audio

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.sitespi.HtmlUrlCleaner

/** Kikoeru DSL token construction, scope mapping and human-readable feed titles. */
internal object Asmr100FilterTokens {

    fun buildFilterTokens(request: FeedRequest, allowTagExclusions: Boolean): List<String> {
        val filters: AdvancedSearchFilters = request.advancedFilters
        val tokens = ArrayList<String>()

        when (Asmr100FeedPlanBuilder.effectiveCategory(request)) {
            Asmr100Constants.SECTION_CHINESE -> tokens.add("\$lang:CHI\$")
            Asmr100Constants.SECTION_ALL_AGES -> tokens.add("\$age:general\$")
            Asmr100Constants.SECTION_R15 -> tokens.add("\$age:r15\$")
            Asmr100Constants.SECTION_R18 -> tokens.add("\$age:adult\$")
            Asmr100Constants.SECTION_BINAURAL -> tokens.add("\$tag:バイノーラル/ダミヘ\$")
            Asmr100Constants.SECTION_EAR_CLEANING -> tokens.add("\$tag:耳かき\$")
            Asmr100Constants.SECTION_WHISPER -> tokens.add("\$tag:ささやき\$")
        }

        val effectiveLang = filters.siteLanguages[Asmr100Constants.SITE_ID]?.takeIf { it != ComicLanguage.ALL }
            ?: request.language
        when (effectiveLang) {
            ComicLanguage.CHINESE -> if ("\$lang:CHI\$" !in tokens) tokens.add("\$lang:CHI\$")
            ComicLanguage.JAPANESE -> tokens.add("\$lang:JPN\$")
            ComicLanguage.CHINESE_AND_JAPANESE -> tokens.add("\$-lang:ENG\$")
            ComicLanguage.ALL -> Unit
        }

        filters.includeTags.forEach { rawTag ->
            sanitizeDslValue(rawTag)?.let { clean ->
                tokens.add("\$tag:$clean\$")
            }
        }
        if (allowTagExclusions) {
            filters.excludeTags.forEach { rawTag ->
                sanitizeDslValue(rawTag.trim().removePrefix("-"))?.let { clean ->
                    tokens.add("\$-tag:$clean\$")
                }
            }
        }
        filters.brand?.let(::sanitizeDslValue)?.let { circle ->
            tokens.add("\$circle:$circle\$")
        }
        filters.minDurationMinutes?.takeIf { it > 0 }?.let { mins ->
            tokens.add("\$duration:${mins}m\$")
        }
        filters.maxDurationMinutes?.takeIf { it > 0 }?.let { mins ->
            tokens.add("\$-duration:${mins}m\$")
        }
        filters.minRating?.takeIf { it in 1..5 }?.let { rating ->
            tokens.add("\$rate:$rating\$")
        }

        return tokens.distinct()
    }

    /**
     * Converts a user query + [SearchScope] into `(primaryToken, optionalCircleFallbackToken)`.
     */
    fun buildScopeTokens(rawQuery: String, scope: SearchScope): Pair<String?, String?> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return null to null
        return when (scope) {
            SearchScope.ALL -> trimmed to null
            SearchScope.TAG -> {
                if (trimmed.startsWith("\$tag:") && trimmed.endsWith("\$")) {
                    trimmed to null
                } else {
                    sanitizeDslValue(trimmed)?.let { "\$tag:$it\$" } to null
                }
            }
            SearchScope.AUTHOR -> when {
                trimmed.startsWith("\$va:", ignoreCase = true) && trimmed.endsWith("\$") ->
                    trimmed to null
                trimmed.startsWith("\$circle:", ignoreCase = true) && trimmed.endsWith("\$") ->
                    trimmed to null
                trimmed.startsWith(Asmr100Constants.VA_PREFIX, ignoreCase = true) ->
                    sanitizeDslValue(trimmed.substring(Asmr100Constants.VA_PREFIX.length))
                        ?.let { "\$va:$it\$" } to null
                trimmed.startsWith(Asmr100Constants.CIRCLE_PREFIX, ignoreCase = true) ->
                    sanitizeDslValue(trimmed.substring(Asmr100Constants.CIRCLE_PREFIX.length))
                        ?.let { "\$circle:$it\$" } to null
                else -> {
                    val clean = sanitizeDslValue(trimmed)
                    if (clean == null) null to null else "\$va:$clean\$" to "\$circle:$clean\$"
                }
            }
            SearchScope.CHARACTER -> trimmed to null
        }
    }

    fun sanitizeDslValue(raw: String): String? {
        val cleaned = HtmlUrlCleaner.cleanText(raw)
            .replace("$", "")
            .trim()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    fun feedTitle(request: FeedRequest): String {
        val rawQuery = request.query?.trim().orEmpty()
        if (rawQuery.isNotEmpty()) {
            return when {
                rawQuery.startsWith(Asmr100Constants.VA_PREFIX, ignoreCase = true) ->
                    "CV：${rawQuery.substring(Asmr100Constants.VA_PREFIX.length)}"
                rawQuery.startsWith(Asmr100Constants.CIRCLE_PREFIX, ignoreCase = true) ->
                    "社团：${rawQuery.substring(Asmr100Constants.CIRCLE_PREFIX.length)}"
                rawQuery.startsWith("\$va:", ignoreCase = true) && rawQuery.endsWith("\$") ->
                    "CV：${rawQuery.substring(4, rawQuery.length - 1)}"
                rawQuery.startsWith("\$circle:", ignoreCase = true) && rawQuery.endsWith("\$") ->
                    "社团：${rawQuery.substring(8, rawQuery.length - 1)}"
                rawQuery.startsWith("\$tag:", ignoreCase = true) && rawQuery.endsWith("\$") ->
                    rawQuery.substring(5, rawQuery.length - 1)
                else -> rawQuery
            }
        }
        val sectionId = if (
            request.section == Asmr100Constants.SECTION_RECOMMENDER ||
            request.section == Asmr100Constants.SECTION_RECOMMEND
        ) {
            request.section
        } else {
            Asmr100FeedPlanBuilder.effectiveCategory(request) ?: request.section
        }
        asmr100Sections.firstOrNull { !it.isDirectory && (it.id == sectionId || it.category == sectionId) }?.let {
            return it.title
        }
        return when (request.sort) {
            FeedSort.POPULAR, FeedSort.VIEWS -> "人气音声"
            FeedSort.RATING -> "高分精选"
            FeedSort.TRENDING -> "热门评价"
            FeedSort.LIKES -> "热议音声"
            FeedSort.DURATION -> "超长音声"
            FeedSort.RANDOM -> "手气不错"
            FeedSort.OLDEST -> "早期音声"
            else -> "最新音声"
        }
    }

    fun directoryWorkUrl(token: String): String =
        "${Asmr100Constants.BASE_URL}/works?keyword=${HtmlUrlCleaner.encodeQueryParam(token)}"
}
