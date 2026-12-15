package com.raven.app.feature.reader

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun ReaderScreenSheets(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    openWorkDetail: () -> Unit,
) {
    when (val sheet = uiState.activeSheet) {
        is ReaderSheet.Comments -> {
            ReaderDiscussionSheet(
                actions.work.collectAsStateWithLifecycle().value,
                sheet.url ?: uiState.discussionUrl,
                sheet.title ?: uiState.activeDetail?.item?.extra?.get("chapterName").orEmpty().ifBlank { uiState.displayTitle },
                sheet.preview,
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
        is ReaderSheet.Settings -> {
            ReaderPreferencesSheet(uiState, actions, sheet.initial)
        }
        ReaderSheet.NONE -> Unit
    }
}

/** 阅读器首入引导：顶部内联横幅，与画面同屏共存，可随时关闭（DESIGN_SYSTEM §8.4）。 */
@Composable
internal fun BoxScope.ReaderTutorial(uiState: ReaderUiState, actions: ReaderScreenActions) {
    if (!uiState.showReaderTutorial || uiState.detail == null) return
    ReaderInlineGuide(
        title = "阅读器使用引导",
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
                description = "轻点中央呼出工具栏，不同来源可以调整工具栏和「更多设置」中的入口。双击或双指捏合可缩放画面。",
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
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = if (uiState.chromeVisible) 92.dp else 44.dp, start = 16.dp, end = 16.dp)
            .testTag(ReaderTestTags.READER_INLINE_GUIDE),
    )
}
