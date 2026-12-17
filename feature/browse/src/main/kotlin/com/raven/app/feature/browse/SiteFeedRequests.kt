package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.TagDisplayText
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.AccountFolders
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
    val folder = route.section?.trim() == AccountFolders.SECTION
    val section = if (folder) plugin?.accountFolders?.section else
        sections.firstOrNull { !it.isDirectory && it.id == route.section?.trim() }
        ?: sections.firstOrNull { !it.isDirectory && !route.category.isNullOrBlank() && it.category == route.category }
    val requiresAuth = folder || plugin?.authProvider?.requiresAuthGate == true || section?.requiresAuth == true

    // Rank endpoints have a fixed audience. A theme stays available as its own tab, never a rank parameter.
    private val ranks = sections.filter { it.groupTitle == "排行榜" && !it.isDirectory && !it.requiresAuth }
    private val hasDimensions = sections.any { it.groupTitle in categoryDimensions && it.groupTitle != "题材" }
    private val rankTabs = ranks.isNotEmpty() && (section?.groupTitle == "排行榜" ||
        (section?.groupTitle == "题材" && !hasDimensions))

    // Only public, non-directory sections can replace an unscoped listing.
    val refinements: List<SiteSectionSpec> = when {
        requiresAuth || querySlug != null || route.includeTags.isNotEmpty() -> emptyList()
        rankTabs -> listOfNotNull(section?.takeIf { it.groupTitle == "题材" }) + ranks
        section?.groupTitle in setOf("类型", "分区") -> sections.filter { it.groupTitle == section?.groupTitle }
        section != null && section.groupTitle in categoryDimensions && section.id == section.category ->
            sections.filter { it.groupTitle in categoryDimensions && it.id == it.category }
        else -> emptyList()
    }.filterNot { it.isDirectory || it.requiresAuth }
    val tabs = refinements.isNotEmpty() && (rankTabs || section?.groupTitle == "分区")
    val sortIndependent = refinements.isNotEmpty() && section?.groupTitle == "类型"

    fun resolveSection(override: String?, sort: FeedSort): SiteSectionSpec? {
        if (override == null || refinements.isEmpty() || (tabs && override.isEmpty())) return section
        if (override.isNotEmpty()) return refinements.firstOrNull { it.id == override } ?: section
        val base = if (sortIndependent && sort == FeedSort.DEFAULT) "home" else "latest"
        return sections.firstOrNull { it.id == base && !it.isDirectory && !it.requiresAuth }
            ?: sections.firstOrNull { hasDimensions && it.id == "popular" && !it.isDirectory && !it.requiresAuth }
            ?: section
    }

    fun build(
        sort: FeedSort,
        language: ComicLanguage,
        page: Int,
        cursor: String?,
        override: String? = null,
    ): FeedRequest {
        val current = resolveSection(override, sort)
        return FeedRequest(
            siteId = siteId ?: SiteId.of("unknown"),
            section = if (override == null) route.section else current?.id,
            category = if (override == null) route.category else current?.category?.takeIf(String::isNotBlank),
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
        // Only tag feeds translate/localize their title; author and character names stay verbatim.
        fun tagLabel(value: String): String {
            if (scope != SearchScope.TAG) return value
            val translated = if (translateTags) tagDictionary.displayLabel(value, value) else value
            return TagDisplayText.display(translated)
        }
        if (!explicitTitle.isNullOrBlank()) return tagLabel(explicitTitle)
        if (!serverTitle.isNullOrBlank()) return serverTitle
        if (!sectionTitle.isNullOrBlank()) return sectionTitle
        if (querySlug != null) return "${scope.displayLabel()}：${tagLabel(querySlug)}"
        return route.category?.takeIf(String::isNotBlank) ?: siteName
    }
}

private val categoryDimensions = setOf("题材", "地区", "受众", "连载状态")
