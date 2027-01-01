package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.ravenHorizontalEdgeFade
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaItem

@Composable
internal fun ChapterPickerHeader(
    chapters: List<MediaItem>,
    loading: Boolean,
    title: String,
    readState: ChapterPickerReadState,
    onOpenNextUnread: ((MediaItem) -> Unit)?,
    ascending: Boolean,
    onToggleAscending: () -> Unit,
    filter: ChapterFilter,
    onFilter: (ChapterFilter) -> Unit,
    visibleCount: Int,
    onLocate: (() -> Unit)?,
    onSelect: (MediaItem) -> Unit,
) {
    val canJump = chapters.size > 24
    var jumping by rememberSaveable(chapters.firstOrNull()?.id, canJump) { mutableStateOf(false) }
    var showTimeline by rememberSaveable(chapters.firstOrNull()?.id) { mutableStateOf(false) }
    val timeline = remember(chapters) { buildChapterUpdateTimeline(chapters) }
    val filterScroll = rememberScrollState()
    val completedCount = remember(chapters, readState.progressByMediaId) {
        chapters.count { readState.isCompleted(it.id) }
    }
    val summary = when {
        loading -> "章节载入中…"
        chapters.isEmpty() -> "暂无章节"
        else -> chapterSummary(filter, visibleCount, chapters.size, completedCount)
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChapterPickerTitleRow(
            title, summary, readState, onOpenNextUnread?.takeIf { chapters.isNotEmpty() },
            ascending, onToggleAscending, onLocate,
        )
        if (canJump && jumping) {
            ChapterJumpBar(chapters, onSelect, onDismiss = { jumping = false })
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ChapterFilters(
                    filter, onFilter, compact = canJump,
                    modifier = Modifier.weight(1f).ravenHorizontalEdgeFade(filterScroll, 12.dp).horizontalScroll(filterScroll),
                )
                if (timeline.days.isNotEmpty()) {
                    RavenCompactActionPill(
                        text = "更新节奏",
                        onClick = { showTimeline = true },
                        modifier = Modifier.testTag("chapter_update_timeline_button"),
                    )
                }
                if (canJump) ChapterShortcuts(chapters, readState, onSelect, onJump = { jumping = true })
            }
        }
    }
    if (showTimeline && timeline.days.isNotEmpty()) {
        UpdateTimelineSheet(timeline = timeline, onDismiss = { showTimeline = false })
    }
}

private fun chapterSummary(filter: ChapterFilter, visible: Int, total: Int, completed: Int): String = when {
    filter != ChapterFilter.ALL -> "${filter.label} $visible / $total 章"
    completed > 0 -> "共 $total 章 · 已读 $completed 章"
    else -> "共 $total 章"
}

@Composable
private fun ChapterPickerTitleRow(
    title: String,
    summary: String,
    readState: ChapterPickerReadState,
    onOpenNextUnread: ((MediaItem) -> Unit)?,
    ascending: Boolean,
    onToggleAscending: () -> Unit,
    onLocate: (() -> Unit)?,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = colors.inkSecondary,
            )
        }
        if (onLocate != null) {
            RavenCompactActionPill("定位当前", onLocate, Modifier.testTag("chapter_locate_current"))
        }
        if (onOpenNextUnread != null) {
            val next = readState.nextUnreadChapter
            RavenFilterChip(
                label = readState.nextUnreadBoundaryLabel?.takeIf { next == null } ?: "下一未读",
                selected = false,
                leadingIcon = RavenIcons.Filled.PlayArrow,
                enabled = next != null,
                onClick = { next?.let(onOpenNextUnread) },
                modifier = Modifier.testTag("gallery_chapter_next_unread"),
            )
        }
        RavenFilterChip(
            label = if (ascending) "正序" else "倒序",
            selected = false,
            leadingIcon = RavenIcons.AutoMirrored.Sort,
            onClick = onToggleAscending,
            modifier = Modifier.testTag("chapter_sort_chip"),
        )
    }
}

@Composable
private fun ChapterFilters(
    filter: ChapterFilter,
    onFilter: (ChapterFilter) -> Unit,
    compact: Boolean,
    modifier: Modifier,
) {
    Row(
        modifier = modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 6.dp),
    ) {
        ChapterFilter.entries.forEach { option ->
            val tag = Modifier.testTag("chapter_filter_${option.name.lowercase()}")
            val select = { onFilter(option) }
            if (compact) ChapterFilterTab(option.label, filter == option, select, tag)
            else RavenFilterChip(option.label, filter == option, select, tag)
        }
    }
}

@Composable
private fun ChapterFilterTab(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val colors = LocalRavenColors.current
    Box(
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .selectable(selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label, style = MaterialTheme.typography.labelLarge,
            color = if (selected) colors.inkPrimary else colors.inkSecondary,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
        )
        if (selected) {
            Spacer(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp)
                    .size(16.dp, 3.dp).background(colors.crimson, RavenShapes.PillShape),
            )
        }
    }
}

@Composable
private fun ChapterShortcuts(
    chapters: List<MediaItem>,
    readState: ChapterPickerReadState,
    onSelect: (MediaItem) -> Unit,
    onJump: () -> Unit,
) {
    val last = remember(chapters, readState.progressByMediaId) {
        chapters.asSequence().mapNotNull { chapter ->
            val progress = readState.progressByMediaId[chapter.id] ?: return@mapNotNull null
            if (progress.siteId == chapter.siteId) chapter to progress.updatedAt else null
        }.maxByOrNull { it.second }?.first
    }
    if (last != null) {
        RavenCompactActionPill("上次读到", { onSelect(last) }, Modifier.testTag("chapter_last_read"))
    }
    RavenCompactActionPill(
        text = stringResource(R.string.gallery_chapter_jump),
        onClick = onJump,
        modifier = Modifier.testTag("chapter_jump_open"),
    )
}

