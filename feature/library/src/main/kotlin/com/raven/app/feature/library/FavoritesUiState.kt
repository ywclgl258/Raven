package com.raven.app.feature.library

import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

/** Grouping modes for the favorites screen (mirrors the downloads grouping model). */
enum class FavoriteGroupMode(val label: String) {
    NONE("不分组"),
    FOLDER("自定义文件夹"),
    TAG("按标签"),
    AUTHOR("按作者"),
    SITE("按站点"),
    KIND("按类型");

    companion object {
        fun fromPreference(raw: String?): FavoriteGroupMode =
            entries.firstOrNull { it.name == raw } ?: NONE
    }
}

/** Kind filter kept only for legacy route-scoped entry points; not shown in the UI. */
enum class FavoriteKindFilter(val label: String, val kind: FavoriteKind?) {
    ALL("全部", null),
    VIDEO("视频", FavoriteKind.VIDEO),
    COMIC("漫画", FavoriteKind.COMIC),
    PHOTO("写真", FavoriteKind.PHOTO),
    AUDIO("音声", FavoriteKind.AUDIO),
}

data class FavoriteFolderSummary(
    val id: String,
    val name: String,
    val position: Int,
    val count: Int,
)

data class FavoriteTagOption(val key: String, val label: String, val count: Int)

data class FavoriteSection(
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val items: List<FavoriteItem>,
    /** True when this section is a user folder (renders a folder icon + management affordance). */
    val folderId: String? = null,
    val isCollapsed: Boolean = false,
)

data class FavoritesUiState(
    val searchQuery: String = "",
    val kindFilter: FavoriteKindFilter = FavoriteKindFilter.ALL,
    val siteFilter: SiteId? = null,
    val groupMode: FavoriteGroupMode = FavoriteGroupMode.NONE,
    val totalCount: Int = 0,
    val items: List<FavoriteItem> = emptyList(),
    val sections: List<FavoriteSection> = emptyList(),
    val folders: List<FavoriteFolderSummary> = emptyList(),
    val foldersByKey: Map<String, Set<String>> = emptyMap(),
    val effectiveAuthors: Map<String, List<String>> = emptyMap(),
    val tagsByKey: Map<String, List<TagRef>> = emptyMap(),
    val tagOptions: List<FavoriteTagOption> = emptyList(),
    val siteOptions: List<SiteFilterOption> = emptyList(),
    val siteLabels: Map<SiteId, String> = emptyMap(),
    val shelves: List<ShelfWithSummary> = emptyList(),
    val selectionMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
    internal val visibility: PrivateLibraryVisibility? = null,
)

/** Wrapper passed through Koin `parametersOf(...)` to avoid `@JvmInline value class` boxing issues. */
data class FavoritesParams(
    val initialSiteId: SiteId? = null,
)
