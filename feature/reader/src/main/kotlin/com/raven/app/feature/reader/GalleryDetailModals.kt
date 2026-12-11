package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.raven.app.core.designsystem.component.RavenFeatureTutorialDialog
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons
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
                navigator.openTagSearch(activeTagAction.tag, crossSite, sourceSiteId = uiState.siteId)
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
                navigator.openAuthorSearch(activeAuthorAction, crossSite, sourceSiteId = uiState.siteId)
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

    if (uiState.showDetailTutorial && uiState.detail != null) {
        RavenFeatureTutorialDialog(
            featureTitle = "作品详情页导览",
            steps = listOf(
                RavenTutorialStep(
                    badge = "核心操作",
                    title = "收藏 · 追更 · 本地点赞",
                    description = "「收藏」保存作品本身；「追更」在有连载来源的站点直接订阅后续章节；「点赞」在本地记录该作品的标签权重，专门用于驱动鸦巢的智能推荐。",
                    icon = RavenIcons.Filled.ThumbUp,
                ),
                RavenTutorialStep(
                    badge = "标签菜单",
                    title = "标签快捷操作",
                    description = "轻点标签即可搜索相关作品。长按可订阅标签更新、复制标签名或编辑中文译名。",
                    icon = RavenIcons.Outlined.Search,
                ),
            ),
            onComplete = actions.tutorialActions.completeDetailTutorial,
            onSkipAll = actions.tutorialActions.skipAllTutorials,
        )
    }
}
