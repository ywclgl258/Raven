package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule

/** 资料库普通片单和智能片单的写操作回调。 */
data class LibraryHubShelfActions(
    val onCreateShelf: (name: String, note: String, isPinned: Boolean) -> Unit,
    val onUpdateShelf: (shelfId: String, name: String, note: String, isPinned: Boolean) -> Unit,
    val onToggleShelfPinned: (Shelf) -> Unit,
    val onDeleteShelf: (String) -> Unit,
    val onSaveSmartShelf: (
        id: String,
        name: String,
        rule: SmartShelfRule,
        mediaKindFilter: MediaKind?,
        siteIdFilter: SiteId?,
        isPinned: Boolean,
        filterSpec: SmartShelfFilterSpec,
    ) -> Unit,
    val onDeleteSmartShelf: (String) -> Unit,
    val onDismissMessage: () -> Unit,
)

/** 「鸦巢」顶栏的状态切片：离线下载 / 收藏的顶栏状态与顶栏展示配置。 */
data class LibraryHubTopBarStates(
    val downloadsTopBar: HubDownloadsTopBarState? = null,
    val favoritesTopBar: HubFavoritesTopBarState? = null,
    val topBarConfig: LibraryHubTopBarConfig = LibraryHubTopBarConfig(),
)

/** 「鸦巢」各分栏的可插拔内容槽位：搜索入口、本地库与离线下载 / 收藏分栏。 */
data class LibraryHubContentSlots(
    val librarySearch: (@Composable () -> Unit)? = null,
    val topBarSearchAction: (@Composable () -> Unit)? = null,
    val localLibrary: @Composable () -> Unit = {},
    val downloadsContent: (@Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit)? = null,
    val favoritesContent: (@Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit)? = null,
)
