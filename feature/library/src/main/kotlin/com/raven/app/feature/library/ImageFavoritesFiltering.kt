package com.raven.app.feature.library

import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import java.util.Locale

/** Only the user inputs that actually change the filtered image list. */
internal data class ImageFavoritesFilter(
    val searchQuery: String,
    val siteFilter: SiteId?,
    val tagFilter: String?,
)

/** Expensive tag/search projection plus the full id set used to prune stale selections. */
internal data class ImageFavoritesBase(
    val state: ImageFavoritesUiState,
    val existingIds: Set<String>,
)

/** Recomputes tag options, labels and the filtered list only when the filter/list changes. */
internal fun buildImageFavoritesBase(
    allImages: List<ImageFavorite>,
    workTags: Map<String, List<TagRef>>,
    filter: ImageFavoritesFilter,
    siteRegistry: SiteRegistry,
): ImageFavoritesBase {
    val query = filter.searchQuery.trim().lowercase(Locale.ROOT)
    val siteLabels = allImages.map { it.siteId }.distinct().associateWith(siteRegistry::displayNameFor)
    val tagsByWork = allImages.map(ImageFavorite::workKey).distinct().associateWith { key ->
        workTags[key].orEmpty().mapNotNull(TagRef::toImageFavoriteTag)
    }
    val tagOptions = tagsByWork.values.flatten().distinctBy(ImageFavoriteTag::key)
        .sortedWith(compareBy<ImageFavoriteTag> { it.label }.thenBy { it.namespace })
    val selectedTag = tagOptions.firstOrNull { it.key == filter.tagFilter }
    val filtered = allImages.filter { favorite ->
        val matchesQuery = query.isEmpty() || favorite.mediaTitle.lowercase(Locale.ROOT).contains(query) ||
            siteLabels.getValue(favorite.siteId).lowercase(Locale.ROOT).contains(query) ||
            favorite.siteId.value.lowercase(Locale.ROOT).contains(query)
        val matchesSite = filter.siteFilter == null || favorite.siteId == filter.siteFilter
        val matchesTag = selectedTag == null || tagsByWork.getValue(favorite.workKey).any { it.key == selectedTag.key }
        matchesQuery && matchesSite && matchesTag
    }
    return ImageFavoritesBase(
        state = ImageFavoritesUiState(
            searchQuery = filter.searchQuery,
            siteFilter = filter.siteFilter,
            totalCount = allImages.size,
            items = filtered,
            siteOptions = siteRegistry.buildSiteFilterOptions(allImages.map(ImageFavorite::siteId)),
            siteLabels = siteLabels,
            tagOptions = tagOptions,
            selectedTag = selectedTag,
        ),
        existingIds = allImages.mapTo(HashSet(), ImageFavorite::id),
    )
}
