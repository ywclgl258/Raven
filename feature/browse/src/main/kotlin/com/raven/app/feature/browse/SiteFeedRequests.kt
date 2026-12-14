package com.raven.app.feature.browse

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
    private val filters = AdvancedSearchFilters(includeTags = route.includeTags.map(String::trim).filter(String::isNotEmpty))
    private val sections = plugin?.descriptor?.sections.orEmpty()
    val section = sections.firstOrNull { !it.isDirectory && it.id == route.section?.trim() }
        ?: sections.firstOrNull { !it.isDirectory && !route.category.isNullOrBlank() && it.category == route.category }
    val requiresAuth = plugin?.authProvider?.requiresAuthGate == true || section?.requiresAuth == true

    fun build(
        sort: FeedSort,
        language: ComicLanguage,
        page: Int,
        cursor: String?,
    ): FeedRequest {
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
            mediaKind = mediaKind ?: section?.mediaKind,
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
