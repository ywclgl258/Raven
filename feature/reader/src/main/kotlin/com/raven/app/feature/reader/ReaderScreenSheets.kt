package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenFeatureTutorialDialog
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun ReaderScreenSheets(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    openWorkDetail: () -> Unit,
) {
    when (uiState.activeSheet) {
        ReaderSheet.THUMBNAILS -> {
            ReaderThumbnailsSheet(
                uiState = uiState,
                onLoadThumbnailBitmap = actions.viewportActions.loadThumbnailBitmap,
                onSelectPage = { page ->
                    actions.navigationActions.jumpToPage(page, 0, true, uiState.displayMediaId)
                },
                onDismiss = actions.panelActions.dismissSheet,
            )
        }
        ReaderSheet.BOOKMARKS -> {
            ReaderBookmarksSheet(
                currentPage = uiState.displayCurrentPage,
                isCurrentPageBookmarked = uiState.isCurrentPageBookmarked,
                bookmarks = uiState.pageBookmarks,
                onToggleCurrentPageBookmark = actions.panelActions.toggleCurrentPageBookmark,
                onJumpToBookmark = actions.navigationActions.jumpToBookmark,
                onDeleteBookmark = actions.pageActions.deletePageBookmark,
                onDismiss = actions.panelActions.dismissSheet,
            )
        }
        ReaderSheet.CHAPTERS -> {
            ReaderChaptersSheet(
                uiState = uiState,
                onSelectChapter = actions.navigationActions.openChapter,
                onRefresh = actions.navigationActions.refreshChapters,
                onOpenDetail = openWorkDetail,
                onDismiss = actions.panelActions.dismissSheet,
            )
        }
        ReaderSheet.SETTINGS -> {
            ReaderPreferencesSheet(uiState, actions)
        }
        ReaderSheet.NONE -> Unit
    }
}

@Composable
internal fun ReaderTutorial(uiState: ReaderUiState, actions: ReaderScreenActions) {
    if (uiState.showReaderTutorial && uiState.detail != null) {
        RavenFeatureTutorialDialog(
            featureTitle = "阅读器使用引导",
            steps = listOf(
                RavenTutorialStep(
                    badge = "连载沉浸阅读",
                    title = "条漫章末上拉切话 · 连续滚动自动衔接",
                    description = "在条漫模式下阅读连载漫画时，接近章末会自动预热下一话；滑至底部继续上拉即可切往下一话，开启「平滑连续滚动」时则会自动无缝拼接后续章节。",
                    icon = RavenIcons.Outlined.AutoStories,
                ),
                RavenTutorialStep(
                    badge = "阅读控制",
                    title = "轻点呼出菜单 · 双指缩放",
                    description = "轻点屏幕中央显示或隐藏顶底工具栏，可随时切换目录、条漫/左翻/右翻/双页模式与亮度；双击或双指捏合可流畅缩放细节。",
                    icon = RavenIcons.Outlined.Tune,
                ),
                RavenTutorialStep(
                    badge = "高光与书签",
                    title = "单图收藏与页码书签",
                    description = "右上角可将当前精彩画面加入「单图收藏」或打上页码书签，退出阅读器时会自动保存精准阅读进度。",
                    icon = RavenIcons.Outlined.GridView,
                ),
            ),
            onComplete = actions.panelActions.completeReaderTutorial,
            onSkipAll = actions.panelActions.skipAllTutorials,
        )
    }
}
