package com.raven.app.feature.library

/** Top-bar presentation config for [LibraryHubScreen]; pure data, no ViewModel coupling. */
data class LibraryHubTopBarConfig(
    val showBackButton: Boolean = false,
    val onBack: (() -> Unit)? = null,
    val explicitTitle: String? = null,
    val tabChangedByUser: Boolean = false,
)

internal fun resolveInitialLibraryHubTab(initialTab: String?): LibraryHubTab? = when (initialTab?.lowercase()) {
    "downloads" -> LibraryHubTab.DOWNLOADS
    "local" -> LibraryHubTab.LOCAL
    "images" -> LibraryHubTab.IMAGE_FAVORITES
    "favorites" -> LibraryHubTab.FAVORITES
    "shelves" -> LibraryHubTab.SHELVES
    else -> null
}

internal fun resolveLibraryHubTopBarTitle(
    selectedTab: LibraryHubTab,
    showBackButton: Boolean,
    explicitTitle: String? = null,
    tabChangedByUser: Boolean = false,
): String {
    if (!showBackButton) return "鸦巢"
    if (!tabChangedByUser && !explicitTitle.isNullOrBlank()) return explicitTitle
    return when (selectedTab) {
        LibraryHubTab.FAVORITES -> "全部收藏"
        LibraryHubTab.SHELVES -> "片单"
        LibraryHubTab.DOWNLOADS -> "离线下载"
        LibraryHubTab.LOCAL -> "本地导入"
        LibraryHubTab.IMAGE_FAVORITES -> "单图收藏"
    }
}
