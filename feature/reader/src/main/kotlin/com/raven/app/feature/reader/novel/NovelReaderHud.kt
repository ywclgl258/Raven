package com.raven.app.feature.reader.novel

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSlider
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.NovelReaderTheme
import com.raven.app.core.designsystem.theme.RavenElevationLevel
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ravenElevation
import com.raven.app.core.designsystem.theme.ravenMediaHudSurface
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.ReaderTopAction
import com.raven.app.feature.reader.R
import com.raven.app.feature.reader.ReaderControlRows
import com.raven.app.feature.reader.ReaderDiscussionSheet
import com.raven.app.feature.reader.ReaderMenu
import com.raven.app.feature.reader.ReaderSettingsMenu
import com.raven.app.feature.reader.ReaderSettingsPage
import com.raven.app.feature.reader.ReaderTopActions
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
    // v4.0: media HUD chrome uses Clear glass; bright reading pages trigger the 35% dimming layer.
    val brightPage = NovelReaderTheme.fromId(uiState.typography.themeId)
        .resolvePalette(colors).canvas.luminance() > 0.5f
    val hudGlass = Modifier.ravenMediaHudSurface(brightBackdrop = brightPage)
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = uiState.showChrome,
            enter = RavenMotion.mediaChromeEnter(motionReduced),
            exit = RavenMotion.mediaChromeExit(motionReduced),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().then(hudGlass).statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenIconButton(onClick = onBack, icon = RavenIcons.AutoMirrored.ArrowBack, contentDescription = "返回")
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(uiState.content?.title ?: uiState.novelTitle, style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (uiState.novelTitle.isNotBlank() && uiState.content?.title != uiState.novelTitle) {
                        Text(uiState.novelTitle, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                NovelTopActions(uiState, actions, ttsActive, onToggleTts)
            }
        }
        AnimatedVisibility(
            visible = uiState.showChrome,
            enter = RavenMotion.mediaChromeEnter(motionReduced),
            exit = RavenMotion.mediaChromeExit(motionReduced),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val dockShape = RoundedCornerShape(26.dp)
            Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .ravenElevation(RavenElevationLevel.Chrome, cornerRadius = 26.dp)
                        .ravenMediaHudSurface(brightBackdrop = brightPage, shape = dockShape, borderWidth = 0.85.dp)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    NovelBottomControls(uiState, actions, onExportTxt) {
                        NovelHudProgressRow(uiState, pagedIndex, pagedTotal, onSeekPercent, onJumpPage)
                    }
                }
            }
        }
    }
}

@Composable
private fun NovelTopActions(
    uiState: NovelReaderUiState,
    actions: NovelReaderActions,
    ttsActive: Boolean,
    onToggleTts: () -> Unit,
) {
    val keep = buildSet {
        if (uiState.autoScrollEnabled) add(ReaderTopAction.AUTO_SCROLL)
        if (ttsActive) add(ReaderTopAction.LISTEN)
    }
    ReaderTopActions(
        actions.tocActions.work.collectAsStateWithLifecycle().value.layout.menu.top,
        ReaderTopAction.BOOKMARK to {
            RavenIconButton(
                icon = RavenIcons.Outlined.BookmarkBorder,
                contentDescription = "书签与笔记",
                onClick = { actions.noteActions.setAnnotationsSheetVisible(true) },
            )
        },
        ReaderTopAction.SEARCH to {
            RavenIconButton(
                icon = RavenIcons.Outlined.Search,
                contentDescription = "书内搜索",
                onClick = actions.tocActions.openSearch,
            )
        },
        ReaderTopAction.AUTO_SCROLL to {
            RavenIconButton(
                icon = if (uiState.autoScrollEnabled) RavenIcons.Outlined.Pause else RavenIcons.Outlined.PlayArrow,
                contentDescription = if (uiState.autoScrollEnabled) "暂停自动滚屏" else "开始自动滚屏",
                onClick = actions.navigationActions.toggleAutoScroll,
            )
        },
        ReaderTopAction.LISTEN to {
            RavenIconButton(
                icon = if (ttsActive) RavenIcons.Outlined.StopCircle else RavenIcons.Outlined.Headphones,
                contentDescription = if (ttsActive) "停止听书" else "开始听书",
                onClick = onToggleTts,
            )
        },
        required = keep,
    )
}

@Composable
private fun NovelBottomControls(
    uiState: NovelReaderUiState,
    actions: NovelReaderActions,
    onExportTxt: () -> Unit,
    progress: @Composable () -> Unit,
) {
    val toc = actions.tocActions
    val typography = actions.typographyActions
    NovelChapterControls(
        toc.work.collectAsStateWithLifecycle().value, uiState.content,
        actions.navigationActions.openPreviousChapter, actions.navigationActions.openNextChapter,
        { toc.setTocSheetVisible(true) }, { toc.setSettingsSheetVisible(true) }, onExportTxt,
        pages = novelSettingsPages(
            uiState.typography, uiState.display, typography.updateTypography,
            typography.updateFontFamily, typography.updatePageAnimation,
        ),
        settingsVisible = uiState.showSettingsSheet,
        onDismiss = { toc.setSettingsSheetVisible(false) },
        progress = progress,
    )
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
    pages: List<ReaderSettingsPage> = emptyList(),
    settingsVisible: Boolean = false,
    onDismiss: () -> Unit = {},
    progress: @Composable () -> Unit = {},
) {
    var showComments by rememberSaveable { mutableStateOf(false) }
    var initial by rememberSaveable { mutableStateOf<ReaderSection?>(null) }
    val tools = listOfNotNull(
        ReaderSettingsPage(ReaderSection.CATALOG, "目录", "", RavenIcons.AutoMirrored.List, onOpenToc),
        if (work.hasReaderComments) ReaderSettingsPage(
            ReaderSection.COMMENTS, stringResource(R.string.reader_comments), "", RavenIcons.Outlined.Groups,
            onClick = { showComments = true },
        ) else null,
        ReaderSettingsPage(
            ReaderSection.SETTINGS, "设置", "", RavenIcons.Outlined.Tune,
            onClick = { initial = null; onOpenSettings() },
        ),
        ReaderSettingsPage(ReaderSection.EXPORT, "导出", "", RavenIcons.Outlined.SaveAlt, onExportTxt),
        ReaderSettingsPage(ReaderSection.PREVIOUS, "上一章", "", RavenIcons.Outlined.SkipPrevious, onPrevious),
        ReaderSettingsPage(ReaderSection.NEXT, "下一章", "", RavenIcons.Outlined.SkipNext, onNext),
    )
    val menu = ReaderMenu(work.layout, pages, tools, novel = true)
    ReaderControlRows(menu, { initial = it; onOpenSettings() }, progress)
    if (settingsVisible) ReaderSettingsMenu(menu, onDismiss, initial = initial)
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
