package com.raven.app.feature.reader

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.WorkLayout

/** 底部控制栏与页码滑杆共享的交互回调集合。 */
internal data class ReaderBottomChromeActions(
    val onScrubPreview: (Int) -> Unit,
    val onScrubCommit: (Int) -> Unit,
    val onOpenComments: (() -> Unit)?,
    val chapterComments: Boolean,
    val onToggleSpreadOffset: () -> Unit,
    val onToggleModePanel: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onPreviousChapter: () -> Unit,
    val onNextChapter: () -> Unit,
    val onOpenChapters: () -> Unit,
    val onJumpToPage: (Int) -> Unit = {},
    val layout: WorkLayout = WorkLayout.Default,
    val pages: List<ReaderSettingsPage> = emptyList(),
    val onPage: (ReaderSection) -> Unit = {},
)

/** 页码滑杆依赖的分页快照与拖拽状态。 */
internal data class ReaderPageScrubState(
    val pages: List<Int>,
    val currentPage: Int,
    val totalPages: Int,
    val maxIdx: Int,
    val currentIdx: Int,
    val scrubInteractions: MutableInteractionSource,
    val displayPage: Int,
    val isScrubbingState: MutableState<Boolean>,
    val scrubIndexState: MutableIntState,
)
