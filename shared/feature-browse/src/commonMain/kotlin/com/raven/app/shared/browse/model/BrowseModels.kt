package com.raven.app.shared.browse.model

import androidx.compose.runtime.Immutable
import com.raven.app.shared.browse.image.RavenSiteImageRequest

/** Canonical media kinds supported across Raven v2 browse feeds. */
enum class BrowseMediaKind(val label: String) {
    VIDEO("视频"),
    COMIC("漫画"),
    SERIAL_COMIC("连载"),
    PHOTO("写真"),
    AUDIO("音频"),
    NOVEL("小说"),
}

private val MEDIA_KIND_LOOKUP: Map<String, BrowseMediaKind> = mapOf(
    "video" to BrowseMediaKind.VIDEO,
    "comic" to BrowseMediaKind.COMIC,
    "manga" to BrowseMediaKind.COMIC,
    "serial_comic" to BrowseMediaKind.SERIAL_COMIC,
    "serial" to BrowseMediaKind.SERIAL_COMIC,
    "photo" to BrowseMediaKind.PHOTO,
    "gallery" to BrowseMediaKind.PHOTO,
    "audio" to BrowseMediaKind.AUDIO,
    "novel" to BrowseMediaKind.NOVEL,
)

/** Parses a bridge/plugin media kind string without hardcoding site IDs. */
fun parseBrowseMediaKind(raw: String): BrowseMediaKind =
    MEDIA_KIND_LOOKUP[raw.trim().lowercase()] ?: BrowseMediaKind.COMIC

/** Site selector tab rendered at the top of the browse surface. */
@Immutable
data class BrowseSiteTab(
    val id: String,
    val name: String,
    val primaryKind: BrowseMediaKind,
    val version: String = "0.0.0",
    val isIncognito: Boolean = false,
)

/** Immutable card item surfaced in browse sections and search grids. */
@Immutable
data class BrowseCardItem(
    val id: String,
    val siteId: String,
    val title: String,
    val kind: BrowseMediaKind,
    val subtitle: String = "",
    val coverUrl: String = "",
    val url: String = "",
    val badgeText: String? = null,
    val footerBadgeText: String? = null,
    val tags: List<String> = emptyList(),
    val isFavorited: Boolean = false,
    val coverHeaders: Map<String, String> = emptyMap(),
) {
    /** Stable key across multi-site pagination and deduplication. */
    val compositeKey: String get() = "$siteId:$id"

    fun toImageRequest(): RavenSiteImageRequest = RavenSiteImageRequest(
        siteId = siteId,
        url = coverUrl,
        headers = coverHeaders,
    )
}

/** Named section of browse cards (e.g., latest updates or recommendations). */
@Immutable
data class BrowseSection(
    val id: String,
    val title: String,
    val items: List<BrowseCardItem>,
    val subtitle: String? = null,
)

/** Sort option exposed in the browse filter sheet. */
@Immutable
data class BrowseSortOption(
    val key: String,
    val label: String,
)

/** Active search query and facet filter state for the current site. */
@Immutable
data class BrowseFilterState(
    val query: String = "",
    val sortKey: String = DEFAULT_SORT_KEY,
    val selectedTags: Set<String> = emptySet(),
    val kindFilter: BrowseMediaKind? = null,
) {
    val hasActiveFilters: Boolean
        get() = query.isNotBlank() ||
            sortKey != DEFAULT_SORT_KEY ||
            selectedTags.isNotEmpty() ||
            kindFilter != null

    companion object {
        const val DEFAULT_SORT_KEY: String = "latest"
    }
}

/** Paginated response returned by [com.raven.app.shared.browse.data.BrowseGateway]. */
@Immutable
data class BrowsePageResult(
    val sections: List<BrowseSection> = emptyList(),
    val items: List<BrowseCardItem> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
    val availableSorts: List<BrowseSortOption> = emptyList(),
    val availableTags: List<String> = emptyList(),
)
