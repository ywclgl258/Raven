package com.raven.app.feature.browse

import com.raven.app.core.database.model.ExploreFilterState
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.SitePlugin

internal class ExploreFeedRequests {
    fun supportedSorts(plugin: SitePlugin?, siteId: SiteId, filter: ExploreFilterState, kind: MediaKind?): List<FeedSort> {
        val request = build(plugin, siteId, filter, page = 1, cursor = null, kind = kind)
        return plugin?.feedSource?.supportedSorts(request)?.takeIf { it.isNotEmpty() }
            ?: plugin?.descriptor?.feedSorts?.takeIf { it.isNotEmpty() }
            ?: listOf(FeedSort.NEWEST)
    }

    fun normalize(plugin: SitePlugin?, stored: ExploreFilterState, kind: MediaKind?): ExploreFilterState {
        val filter = stored.withoutTagExclusions()
        val descriptor = plugin?.descriptor ?: return filter
        val effectiveLanguage = filter.language.takeIf { descriptor.hasCapability(SiteCapability.LANGUAGE_FILTER) } ?: ComicLanguage.ALL
        val sections = descriptor.sections.filter { !it.isDirectory && it.supportsDiscoveryKind(descriptor.primaryKind, kind) }
        val validSectionIds = sections.mapTo(HashSet()) { it.id }
        val validCategories = sections.mapNotNull { it.category.takeIf(String::isNotBlank) }.toSet()
        val provisional = filter.copy(
            section = filter.section?.takeIf { it in validSectionIds },
            category = filter.category?.takeIf { it in validCategories },
            language = effectiveLanguage,
        )
        val supportedSorts = supportedSorts(plugin, descriptor.id, provisional, kind)
        val safeSort = provisional.sort.takeIf { it == FeedSort.DEFAULT || it in supportedSorts } ?: FeedSort.DEFAULT
        return provisional.copy(sort = safeSort)
    }

    fun build(
        plugin: SitePlugin?,
        siteId: SiteId,
        filter: ExploreFilterState,
        page: Int,
        cursor: String?,
        kind: MediaKind? = null,
    ): FeedRequest {
        val descriptor = plugin?.descriptor
        val matchedSpec = section(plugin, filter)
        val effectiveSort = filter.sort.takeUnless { it == FeedSort.DEFAULT }
            ?: matchedSpec?.defaultSort ?: descriptor?.feedSorts?.firstOrNull() ?: FeedSort.NEWEST
        val effectiveLanguage = if (descriptor?.hasCapability(SiteCapability.LANGUAGE_FILTER) == true) {
            filter.language
        } else {
            ComicLanguage.ALL
        }
        return FeedRequest(
            siteId = siteId,
            section = requestedSection(plugin, filter, kind)?.id ?: "latest",
            category = filter.category,
            sort = effectiveSort,
            language = effectiveLanguage,
            page = page,
            cursor = cursor,
            mediaKind = matchedSpec?.mediaKind ?: kind,
            advancedFilters = filter.advancedFilters.withoutTagExclusions(),
        )
    }

    fun requestedSection(plugin: SitePlugin?, filter: ExploreFilterState, kind: MediaKind?): SiteSectionSpec? {
        val site = plugin?.descriptor ?: return null
        return section(plugin, filter) ?: site.sections.firstOrNull { !it.isDirectory && it.supportsDiscoveryKind(site.primaryKind, kind) }
    }

    fun section(plugin: SitePlugin?, filter: ExploreFilterState): SiteSectionSpec? {
        val sections = plugin?.descriptor?.sections ?: return null
        return sections.firstOrNull { !it.isDirectory && it.id == filter.section }
            ?: sections.firstOrNull { !it.isDirectory && filter.category != null && it.category == filter.category }
    }
}

internal fun SiteSectionSpec.supportsDiscoveryKind(primary: MediaKind, selected: MediaKind?): Boolean =
    selected == null || (isDirectory && mediaKind == null) || (mediaKind ?: primary) == selected

internal fun ExploreFilterState.withoutTagExclusions(): ExploreFilterState =
    if (advancedFilters.excludeTags.isEmpty()) this else copy(advancedFilters = advancedFilters.withoutTagExclusions())

internal fun AdvancedSearchFilters.withoutTagExclusions(): AdvancedSearchFilters =
    if (excludeTags.isEmpty()) this else copy(excludeTags = emptyList())
