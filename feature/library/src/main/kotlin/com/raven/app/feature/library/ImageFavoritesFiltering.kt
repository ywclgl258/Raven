package com.raven.app.feature.library

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry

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

private class ImageFavoritesFilterResult(
    val tagOptions: List<ImageFavoriteTag>,
    val selectedTag: ImageFavoriteTag?,
    val filtered: List<ImageFavorite>,
)

/** Recomputes tag options, labels and the filtered list only when the filter/list changes. */
internal fun buildImageFavoritesBase(
    allImages: List<ImageFavorite>,
    workTags: Map<String, List<TagRef>>,
    filter: ImageFavoritesFilter,
    siteRegistry: SiteRegistry,
): ImageFavoritesBase {
    val siteLabels = allImages.map { it.siteId }.distinct().associateWith(siteRegistry::displayNameFor)
    val tagsByWork = allImages.map(ImageFavorite::workKey).distinct().associateWith { key ->
        workTags[key].orEmpty().mapNotNull(TagRef::toImageFavoriteTag)
    }
    val result = checkNotNull(
        RustParsers.request(733, {
            text("IMAGE_FAVORITES_FILTER")
            text(filter.searchQuery)
            flag(filter.siteFilter != null)
            text(filter.siteFilter?.value.orEmpty())
            flag(filter.tagFilter != null)
            text(filter.tagFilter.orEmpty())
            int(allImages.size)
            allImages.forEach { favorite ->
                val tags = tagsByWork.getValue(favorite.workKey)
                text(favorite.mediaTitle)
                text(siteLabels.getValue(favorite.siteId))
                text(favorite.siteId.value)
                int(tags.size)
                tags.forEach { tag ->
                    text(tag.key)
                    text(tag.label)
                    text(tag.namespace)
                }
            }
        }) {
            val optCount = count(Int.SIZE_BYTES * 3)
            val tagOptions = List(optCount) {
                ImageFavoriteTag(key = text(), label = text(), namespace = text())
            }
            val selectedIdx = int()
            val selectedTag = if (selectedIdx in tagOptions.indices) tagOptions[selectedIdx] else null
            val filtered = indices(allImages.size).map { allImages[it] }
            ImageFavoritesFilterResult(tagOptions, selectedTag, filtered)
        },
    ) { "Rust image favorites filter (op 733) unavailable" }
    return ImageFavoritesBase(
        state = ImageFavoritesUiState(
            searchQuery = filter.searchQuery,
            siteFilter = filter.siteFilter,
            totalCount = allImages.size,
            items = result.filtered,
            siteOptions = siteRegistry.buildSiteFilterOptions(allImages.map(ImageFavorite::siteId)),
            siteLabels = siteLabels,
            tagOptions = result.tagOptions,
            selectedTag = result.selectedTag,
        ),
        existingIds = allImages.mapTo(HashSet(), ImageFavorite::id),
    )
}
