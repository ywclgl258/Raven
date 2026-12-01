package com.raven.app.feature.library

import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.SiteId

enum class ImageFavoritesGrouping(val label: String) {
    SITE("按站点"),
    WORK("按作品"),
}

data class ImageFavoriteTag(val key: String, val label: String, val namespace: String)

data class ImageFavoritesSelection(
    val active: Boolean = false,
    val ids: Set<String> = emptySet(),
    val exportProgress: String? = null,
)

data class ImageFavoritesUiState(
    val searchQuery: String = "",
    val siteFilter: SiteId? = null,
    val totalCount: Int = 0,
    val items: List<ImageFavorite> = emptyList(),
    val siteOptions: List<SiteFilterOption> = emptyList(),
    val siteLabels: Map<SiteId, String> = emptyMap(),
    val grouping: ImageFavoritesGrouping = ImageFavoritesGrouping.SITE,
    val tagOptions: List<ImageFavoriteTag> = emptyList(),
    val selectedTag: ImageFavoriteTag? = null,
    val selection: ImageFavoritesSelection = ImageFavoritesSelection(),
    val message: String? = null,
)

internal data class ImageFavoritesSlides(val images: List<ImageFavorite>, val startPage: Int)
