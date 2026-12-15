package com.raven.app.feature.reader.novel

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSlider
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.feature.reader.R
import com.raven.app.feature.reader.ReaderDiscussionSheet
import com.raven.app.feature.reader.ReaderWork
import kotlin.math.roundToInt

@Composable
internal fun NovelReaderHudOverlay(
    uiState: NovelReaderUiState,
    ttsActive: Boolean,
    pagedIndex: Int,
    pagedTotal: Int,
    onBack: () -> Unit,
    onToggleTts: () -> Unit,
    onExportTxt: () -> Unit,
    onSeekPercent: (Int) -> Unit,
    onJumpPage: (Int) -> Unit,
    actions: NovelReaderActions,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = uiState.showChrome,
            enter = RavenMotion.mediaChromeEnter(motionReduced),
            exit = RavenMotion.mediaChromeExit(motionReduced),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().background(colors.surface1).statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenIconButton(onClick = onBack, icon = RavenIcons.AutoMirrored.ArrowBack, contentDescription = "返回")
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(uiState.content?.title ?: uiState.novelTitle, style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (uiState.novelTitle.isNotBlank() && uiState.content?.title != uiState.novelTitle) {
                        Text(uiState.novelTitle, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                RavenIconButton(
                    icon = RavenIcons.Outlined.BookmarkBorder,
                    contentDescription = "书签与笔记",
                    onClick = { actions.noteActions.setAnnotationsSheetVisible(true) },
                )
                RavenIconButton(
                    icon = RavenIcons.Outlined.Search,
                    contentDescription = "书内搜索",
                    onClick = actions.tocActions.openSearch,
                )
                RavenIconButton(
                    icon = if (uiState.autoScrollEnabled) RavenIcons.Outlined.Pause else RavenIcons.Outlined.PlayArrow,
                    contentDescription = if (uiState.autoScrollEnabled) "暂停自动滚屏" else "开始自动滚屏",
                    onClick = actions.navigationActions.toggleAutoScroll,
                )
                RavenIconButton(
                    icon = if (ttsActive) RavenIcons.Outlined.StopCircle else RavenIcons.Outlined.Headphones,
                    contentDescription = if (ttsActive) "停止听书" else "开始听书",
                    onClick = onToggleTts,
                )
            }
        }
        AnimatedVisibility(
            visible = uiState.showChrome,
            enter = RavenMotion.mediaChromeEnter(motionReduced),
            exit = RavenMotion.mediaChromeExit(motionReduced),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().background(colors.surface1).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                NovelHudProgressRow(uiState, pagedIndex, pagedTotal, onSeekPercent, onJumpPage)
                NovelChapterControls(
                    actions.tocActions.work.collectAsStateWithLifecycle().value, uiState.content,
                    actions.navigationActions.openPreviousChapter, actions.navigationActions.openNextChapter,
                    { actions.tocActions.setTocSheetVisible(true) }, { actions.tocActions.setSettingsSheetVisible(true) },
                    onExportTxt,
                )
            }
        }
    }
}

@Composable
internal fun NovelChapterControls(
    work: ReaderWork,
    chapter: NovelChapterContent?,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenToc: () -> Unit,
    onOpenSettings: () -> Unit,
    onExportTxt: () -> Unit,
) {
    var showComments by rememberSaveable { mutableStateOf(false) }
    val comments = stringResource(R.string.reader_comments)
    val tools = listOfNotNull(
        "目录" to onOpenToc,
        if (work.hasReaderComments) comments to { showComments = true } else null,
        "设置" to onOpenSettings,
        "导出" to onExportTxt,
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RavenIconButton(
            icon = RavenIcons.Outlined.SkipPrevious,
            contentDescription = "上一章",
            onClick = onPrevious,
        )
        tools.forEach { (title, action) ->
            RavenTextButton(
                text = title,
                onClick = action,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 2.dp),
                accent = false,
            )
        }
        RavenIconButton(
            icon = RavenIcons.Outlined.SkipNext,
            contentDescription = "下一章",
            onClick = onNext,
        )
    }
    if (showComments) {
        ReaderDiscussionSheet(work, chapter?.url.orEmpty(), chapter?.title.orEmpty()) { showComments = false }
    }
}

@Composable
private fun NovelHudProgressRow(
    uiState: NovelReaderUiState,
    pagedIndex: Int,
    pagedTotal: Int,
    onSeekPercent: (Int) -> Unit,
    onJumpPage: (Int) -> Unit,
) {
    val colors = LocalRavenColors.current
    val isPaged = uiState.typography.readingDirection != NovelReadingDirection.SCROLL
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val label = if (isPaged) "${pagedIndex + 1}/$pagedTotal" else "${uiState.readingPercent}%"
        Text(label, style = MaterialTheme.typography.labelMedium.tabular(), color = colors.inkSecondary)
        if (isPaged && pagedTotal > 1) {
            RavenSlider(
                value = (pagedIndex + 1).toFloat(),
                onValueChange = { onJumpPage((it.roundToInt() - 1).coerceIn(0, pagedTotal - 1)) },
                valueRange = 1f..pagedTotal.toFloat(),
                steps = (pagedTotal - 2).coerceAtLeast(0),
                modifier = Modifier.weight(1f),
            )
        } else {
            RavenSlider(
                value = uiState.readingPercent.toFloat(),
                onValueChange = { onSeekPercent(it.roundToInt()) },
                valueRange = 0f..100f,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
