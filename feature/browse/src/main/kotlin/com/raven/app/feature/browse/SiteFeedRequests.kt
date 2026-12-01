package com.raven.app.feature.browse

import com.raven.app.core.common.BlockedTermExcludeInjection
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

internal class SiteFeedRequests(
    private val route: RavenRoute.SiteFeed,
    private val plugin: SitePlugin?,
    private val siteId: SiteId?,
    private val scope: SearchScope,
    private val querySlug: String?,
    private val tagDictionary: TagDictionary,
) {
    val mediaKind: MediaKind? = route.mediaKind
        ?.let { name -> MediaKind.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
    private val includeTags = route.includeTags.map(String::trim).filter(String::isNotEmpty)

    fun build(
        sort: FeedSort,
        language: ComicLanguage,
        page: Int,
        cursor: String?,
        effectiveBlockedTerms: Collection<String> = emptyList(),
        blockedTermsEnabled: Boolean = true,
    ): FeedRequest {
        val matchedSection = plugin?.descriptor?.sections?.firstOrNull { spec ->
            (!route.section.isNullOrBlank() && spec.id == route.section) ||
                (!route.category.isNullOrBlank() && spec.category == route.category)
        }
        val baseFilters = AdvancedSearchFilters(includeTags = includeTags)
        val filters = if (blockedTermsEnabled) {
            BlockedTermExcludeInjection.apply(baseFilters, effectiveBlockedTerms, tagDictionary)
        } else {
            baseFilters
        }
        return FeedRequest(
            siteId = siteId ?: SiteId.of("unknown"),
            section = route.section,
            category = route.category,
            sort = sort,
            language = language,
            page = page,
            cursor = cursor,
            query = querySlug,
            scope = scope,
            mediaKind = mediaKind ?: matchedSection?.mediaKind,
            advancedFilters = filters,
        )
    }

    fun displayTitle(
        explicitTitle: String?,
        serverTitle: String?,
        sectionTitle: String?,
        translateTags: Boolean,
        siteName: String,
    ): String {
        fun tagLabel(value: String): String =
            if (translateTags && scope == SearchScope.TAG) tagDictionary.displayLabel(value, value) else value
        if (!explicitTitle.isNullOrBlank()) return tagLabel(explicitTitle)
        if (!serverTitle.isNullOrBlank()) return serverTitle
        if (!sectionTitle.isNullOrBlank()) return sectionTitle
        if (querySlug != null) return "${scope.displayLabel()}：${tagLabel(querySlug)}"
        return route.category?.takeIf(String::isNotBlank) ?: siteName
    }
}
