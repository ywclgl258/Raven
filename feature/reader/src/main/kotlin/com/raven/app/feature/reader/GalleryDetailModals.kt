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
    viewModel: GalleryDetailViewModel,
    navigator: ReaderNavigator,
    uiState: GalleryDetailUiState,
    copyToClipboard: (String, String) -> Unit,
) {
    // Tag Long-Press Action Sheet
    val activeTagAction = uiState.tagAction
    if (activeTagAction != null) {
        TagActionBottomSheet(
            state = activeTagAction,
            onDismiss = viewModel::dismissTagActions,
            onSearchTag = { crossSite ->
                viewModel.dismissTagActions()
                navigator.openTagSearch(activeTagAction.tag, crossSite, sourceSiteId = uiState.siteId)
            },
            onCopyTag = { text ->
                viewModel.dismissTagActions()
                copyToClipboard(text, "已复制标签名「$text」")
            },
            onToggleSubscription = { viewModel.toggleTagSubscription(activeTagAction.tag) },
            onSaveCustomTranslation = { chineseName ->
                viewModel.saveCustomTagTranslation(activeTagAction.tag, chineseName)
            },
        )
    }

    // Author Long-Press Action Sheet
    val activeAuthorAction = uiState.authorAction
    if (activeAuthorAction != null) {
        AuthorActionBottomSheet(
            author = activeAuthorAction,
            onDismiss = viewModel::dismissAuthorActions,
            onCopyAuthorName = {
                val text = authorClipboardText(activeAuthorAction)
                viewModel.dismissAuthorActions()
                copyToClipboard(text, "已复制作者名「$text」")
            },
            onSearchAuthor = { crossSite ->
                viewModel.dismissAuthorActions()
                navigator.openAuthorSearch(activeAuthorAction, crossSite, sourceSiteId = uiState.siteId)
            },
        )
    }
}

@Composable
internal fun GalleryDetailModals(
    viewModel: GalleryDetailViewModel,
    navigator: ReaderNavigator,
    uiState: GalleryDetailUiState,
    copyToClipboard: (String, String) -> Unit,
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
            onDismiss = viewModel::dismissDownloadSheet,
            onSelectAll = viewModel::setDownloadAll,
            onPreferOriginal = viewModel::setDownloadPreferOriginal,
            onRangeChange = viewModel::updateDownloadRangeInput,
            onConfirm = viewModel::confirmDownload,
        )
    }

    GalleryTagAndAuthorSheets(viewModel, navigator, uiState, copyToClipboard)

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
            onToggleShelf = viewModel::setShelfMembership,
            onCreateShelf = viewModel::createShelfAndAdd,
            onDismiss = viewModel::dismissShelfPicker,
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
                    title = "轻点搜索 · 长按管理标签",
                    description = "轻点标签即可搜索相关作品。长按可订阅标签更新、复制标签名或编辑中文译名。",
                    icon = RavenIcons.Outlined.Search,
                ),
            ),
            onComplete = viewModel::completeDetailTutorial,
            onSkipAll = viewModel::skipAllTutorials,
        )
    }
}
