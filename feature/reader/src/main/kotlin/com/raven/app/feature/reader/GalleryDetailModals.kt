package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet
import com.raven.app.core.model.SiteCapability

@Composable
internal fun GalleryTagAndAuthorSheets(
    navigator: ReaderNavigator,
    uiState: GalleryDetailUiState,
    copyToClipboard: (String, String) -> Unit,
    actions: GalleryDetailActions,
) {
    // Tag Long-Press Action Sheet
    val activeTagAction = uiState.tagAction
    if (activeTagAction != null) {
        TagActionBottomSheet(
            state = activeTagAction,
            onDismiss = actions.metadataActions.dismissTagActions,
            onSearchTag = { crossSite ->
                actions.metadataActions.dismissTagActions()
                // 站内标签搜索直接进标签筛选页（TAG/CHARACTER scope 与直接点击一致）；只有显式跨站才退回关键词搜索。
                if (crossSite) {
                    navigator.openTagSearch(activeTagAction.tag, crossSite = true, sourceSiteId = uiState.siteId)
                } else {
                    navigator.openTagFeed(uiState.siteId, activeTagAction.tag)
                }
            },
            onCopyTag = { text ->
                actions.metadataActions.dismissTagActions()
                copyToClipboard(text, "已复制标签名「$text」")
            },
            onToggleSubscription = { actions.metadataActions.toggleTagSubscription(activeTagAction.tag) },
            onSaveCustomTranslation = { chineseName ->
                actions.metadataActions.saveCustomTagTranslation(activeTagAction.tag, chineseName)
            },
        )
    }

    // Author Long-Press Action Sheet
    val activeAuthorAction = uiState.authorAction
    if (activeAuthorAction != null) {
        AuthorActionBottomSheet(
            author = activeAuthorAction,
            onDismiss = actions.metadataActions.dismissAuthorActions,
            onCopyAuthorName = {
                val text = authorClipboardText(activeAuthorAction)
                actions.metadataActions.dismissAuthorActions()
                copyToClipboard(text, "已复制作者名「$text」")
            },
            onSearchAuthor = { crossSite ->
                actions.metadataActions.dismissAuthorActions()
                // 站内搜索直接进作者筛选页；只有显式跨站才退回关键词搜索。
                if (crossSite) {
                    navigator.openAuthorSearch(activeAuthorAction, crossSite = true, sourceSiteId = uiState.siteId)
                } else {
                    navigator.openAuthorFeed(uiState.siteId, activeAuthorAction)
                }
            },
        )
    }
}

@Composable
internal fun GalleryDetailModals(
    navigator: ReaderNavigator,
    uiState: GalleryDetailUiState,
    copyToClipboard: (String, String) -> Unit,
    actions: GalleryDetailActions,
) {
    // Selective Page Download Bottom Sheet
    val activeDetail = uiState.detail
    if (uiState.downloadSheet.visible && activeDetail != null) {
        SelectiveDownloadBottomSheet(
            totalPages = activeDetail.pageCount,
            resumePage = uiState.readingProgress?.currentPage,
            sheetState = uiState.downloadSheet,
            completedDownload = uiState.completedDownload,
            onDelete = actions.downloadActions.deleteDownload,
            supportsOriginal = uiState.supportsOriginalDownloads,
            archiveDetail = activeDetail.takeIf {
                uiState.siteDescriptor?.hasCapability(SiteCapability.NATIVE_GALLERY_ARCHIVES) == true
            },
            onDismiss = actions.downloadActions.dismissDownloadSheet,
            onSelectAll = actions.downloadActions.setDownloadAll,
            onPreferOriginal = actions.downloadActions.setDownloadPreferOriginal,
            onRangeChange = actions.downloadActions.updateDownloadRangeInput,
            onConfirm = actions.downloadActions.confirmDownload,
        )
    }

    GalleryTagAndAuthorSheets(navigator, uiState, copyToClipboard, actions)

    if (uiState.showShelfPicker && uiState.detail != null) {
        val options = remember(uiState.shelves, uiState.containingShelfIds) {
            uiState.shelves.map { summary ->
                RavenShelfOption(
                    id = summary.shelf.id,
                    name = summary.shelf.name,
                    itemCount = summary.itemCount,
                    selected = summary.shelf.id in uiState.containingShelfIds,
                )
            }
        }
        RavenShelfPickerSheet(
            title = "加入片单 / 书架",
            shelves = options,
            onToggleShelf = actions.collectionActions.setShelfMembership,
            onCreateShelf = actions.collectionActions.createShelfAndAdd,
            onDismiss = actions.collectionActions.dismissShelfPicker,
        )
    }

}
