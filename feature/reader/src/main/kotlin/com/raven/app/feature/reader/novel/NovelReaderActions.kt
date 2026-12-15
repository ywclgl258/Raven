package com.raven.app.feature.reader.novel

import androidx.compose.runtime.Stable
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.feature.reader.ReaderWork
import kotlinx.coroutines.flow.StateFlow

/** 章节切换与滚动位置。 */
@Stable
internal class NovelNavigationActions(
    val reloadCurrent: () -> Unit,
    val openChapter: (NovelChapterRef) -> Unit,
    val openPreviousChapter: () -> Unit,
    val openNextChapter: () -> Unit,
    val toggleAutoScroll: () -> Unit,
    val onTouchPausesAutoScroll: () -> Unit,
    val toggleChrome: () -> Unit,
    val reportReadingPosition: (blockIndex: Int, percent: Int) -> Unit,
)

/** 阅读会话与分卷加载。 */
@Stable
internal class NovelSessionActions(
    val startReadingSession: () -> Unit,
    val stopReadingSession: () -> Unit,
    val onPageSettled: () -> Unit,
    val ensureVolumeLoaded: (Int) -> Unit,
    val flushProgress: () -> Unit,
)

/** 目录、设置面板与正文搜索。 */
@Stable
internal class NovelTocActions(
    val setTocSheetVisible: (Boolean) -> Unit,
    val setSettingsSheetVisible: (Boolean) -> Unit,
    val work: StateFlow<ReaderWork>,
    val toggleTocOrder: () -> Unit,
    val openSearch: () -> Unit,
    val closeSearch: () -> Unit,
    val setSearchQuery: (String) -> Unit,
    val jumpToHit: (NovelSearchHit) -> Unit,
)

/** 排版与翻页动画。 */
@Stable
internal class NovelTypographyActions(
    val updateTypography: ((NovelTypographySettings) -> NovelTypographySettings) -> Unit,
    val updateFontFamily: (NovelFontFamily) -> Unit,
    val updatePageAnimation: (NovelPageAnimation) -> Unit,
)

/** 划线、书签与批注跳转。 */
@Stable
internal class NovelAnnotationActions(
    val openAnnotationTarget: (NovelSelection) -> Unit,
    val consumeJumpTarget: () -> Unit,
    val toggleAnnotationBookmark: (NovelSelection) -> Unit,
    val highlightSelection: (NovelSelection, String) -> Unit,
    val openNoteEditor: (NovelSelection, String) -> Unit,
    val dismissAnnotationTarget: () -> Unit,
    val jumpToAnnotation: (NovelAnnotation, String?) -> Unit,
    val editAnnotationNote: (NovelAnnotation) -> Unit,
)

/** 笔记编辑与批注列表。 */
@Stable
internal class NovelNoteActions(
    val updateNoteText: (String) -> Unit,
    val updateNoteColor: (String) -> Unit,
    val saveNote: () -> Unit,
    val deleteNote: (NovelNoteDraft) -> Unit,
    val closeNoteEditor: () -> Unit,
    val deleteAnnotation: (NovelAnnotation) -> Unit,
    val setAnnotationsSheetVisible: (Boolean) -> Unit,
    val clearActionMessage: () -> Unit,
)

/**
 * Immutable event sink for the novel reader screen. Built once in [NovelReaderScreen] from the
 * ViewModel and threaded through child composables so they never see the ViewModel itself.
 */
@Stable
internal class NovelReaderActions(
    val navigationActions: NovelNavigationActions,
    val sessionActions: NovelSessionActions,
    val tocActions: NovelTocActions,
    val typographyActions: NovelTypographyActions,
    val annotationActions: NovelAnnotationActions,
    val noteActions: NovelNoteActions,
    val buildTxtExport: suspend () -> String?,
)

/** Builds the immutable novel reader event sink from the screen's ViewModel. */
internal fun novelReaderActions(viewModel: NovelReaderViewModel): NovelReaderActions = NovelReaderActions(
    navigationActions = NovelNavigationActions(
        reloadCurrent = viewModel::reloadCurrent,
        openChapter = viewModel::openChapter,
        openPreviousChapter = { viewModel.openPreviousChapter() },
        openNextChapter = { viewModel.openNextChapter() },
        toggleAutoScroll = viewModel::toggleAutoScroll,
        onTouchPausesAutoScroll = viewModel::onTouchPausesAutoScroll,
        toggleChrome = viewModel::toggleChrome,
        reportReadingPosition = viewModel::reportReadingPosition,
    ),
    sessionActions = NovelSessionActions(
        startReadingSession = viewModel::startReadingSession,
        stopReadingSession = viewModel::stopReadingSession,
        onPageSettled = viewModel::onPageSettled,
        ensureVolumeLoaded = viewModel::ensureVolumeLoaded,
        flushProgress = viewModel::flushProgress,
    ),
    tocActions = NovelTocActions(
        setTocSheetVisible = viewModel::setTocSheetVisible,
        setSettingsSheetVisible = viewModel::setSettingsSheetVisible,
        work = viewModel.work,
        toggleTocOrder = viewModel::toggleTocOrder,
        openSearch = viewModel::openSearch,
        closeSearch = viewModel::closeSearch,
        setSearchQuery = viewModel::setSearchQuery,
        jumpToHit = viewModel::jumpToHit,
    ),
    typographyActions = NovelTypographyActions(
        updateTypography = viewModel::updateTypography,
        updateFontFamily = viewModel::updateFontFamily,
        updatePageAnimation = viewModel::updatePageAnimation,
    ),
    annotationActions = NovelAnnotationActions(
        openAnnotationTarget = viewModel::openAnnotationTarget,
        consumeJumpTarget = viewModel::consumeJumpTarget,
        toggleAnnotationBookmark = viewModel::toggleBookmark,
        highlightSelection = viewModel::highlightSelection,
        openNoteEditor = viewModel::openNoteEditor,
        dismissAnnotationTarget = viewModel::dismissAnnotationTarget,
        jumpToAnnotation = viewModel::jumpToAnnotation,
        editAnnotationNote = viewModel::editAnnotationNote,
    ),
    noteActions = NovelNoteActions(
        updateNoteText = viewModel::updateNoteText,
        updateNoteColor = viewModel::updateNoteColor,
        saveNote = viewModel::saveNote,
        deleteNote = viewModel::deleteNote,
        closeNoteEditor = viewModel::closeNoteEditor,
        deleteAnnotation = viewModel::deleteAnnotation,
        setAnnotationsSheetVisible = viewModel::setAnnotationsSheetVisible,
        clearActionMessage = viewModel::clearActionMessage,
    ),
    buildTxtExport = viewModel::buildTxtExport,
)
