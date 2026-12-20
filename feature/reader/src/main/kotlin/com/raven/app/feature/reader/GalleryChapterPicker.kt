package com.raven.app.feature.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaItem

@Composable
internal fun GalleryChapterPickerSection(
    chapters: List<MediaItem>,
    loading: Boolean,
    error: String?,
    current: ChapterPickerCurrentTarget,
    onSelect: (MediaItem) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "选集",
    fillAvailableHeight: Boolean = false,
    readState: ChapterPickerReadState = ChapterPickerReadState(),
    onLongSelect: ((MediaItem) -> Unit)? = null,
    onOpenNextUnread: ((MediaItem) -> Unit)? = null,
) {
    var ascending by rememberSaveable { mutableStateOf(true) }
    var filter by rememberSaveable { mutableStateOf(ChapterFilter.ALL) }
    val filtered = remember(chapters, filter, readState) {
        filterChapters(chapters, filter, readState)
    }
    val ordered = remember(filtered, ascending) {
        if (ascending) filtered else filtered.asReversed()
    }
    val active = remember(chapters, current) { chapters.firstOrNull(current::matches) }
    val currentIndex = remember(ordered, active) { active?.let { ordered.indexOf(it) } ?: -1 }
    val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = currentIndex.coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val reduced = LocalMotionReduced.current
    LaunchedEffect(currentIndex, filter, ascending) {
        if (ordered.isNotEmpty()) gridState.scrollToItem(currentIndex.coerceAtLeast(0))
    }
    val locate: () -> Unit = {
        if (currentIndex < 0) {
            filter = ChapterFilter.ALL
        } else scope.launch {
            if (reduced) gridState.scrollToItem(currentIndex) else gridState.animateScrollToItem(currentIndex)
        }
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ChapterPickerHeader(
            chapters, loading, title, readState, onOpenNextUnread,
            onLocate = locate.takeIf { fillAvailableHeight && active != null && chapters.size > 1 },
            ascending = ascending, onToggleAscending = { ascending = !ascending },
            filter = filter, onFilter = { filter = it }, visibleCount = ordered.size, onSelect = onSelect,
        )

        ChapterPickerContent(
            chapters, loading, error, active?.id,
            onSelect, onRefresh, fillAvailableHeight, readState, onLongSelect, ordered,
            gridState, filter, onShowAll = { filter = ChapterFilter.ALL },
        )
    }
}

/** 按原始目录定位，筛选、倒序和重名章节都不改变序号。 */
@Composable
internal fun ChapterJumpBar(chapters: List<MediaItem>, onSelect: (MediaItem) -> Unit, onDismiss: () -> Unit) {
    ReaderPositionEditor(
        count = chapters.size,
        hint = stringResource(R.string.gallery_chapter_jump_hint, chapters.size),
        action = stringResource(R.string.gallery_chapter_read),
        cancel = stringResource(R.string.gallery_chapter_cancel_jump),
        inputTag = "chapter_position", actionTag = "chapter_jump", cancelTag = "chapter_jump_cancel",
        resolve = { raw -> raw.toIntOrNull()?.let { chapters.getOrNull(it - 1) } },
        preview = { it.title },
        onSelect = onSelect,
        onDismiss = onDismiss,
    )
}

@Composable
internal fun <T : Any> ReaderPositionEditor(
    count: Int,
    hint: String,
    action: String,
    cancel: String,
    inputTag: String,
    actionTag: String,
    cancelTag: String,
    resolve: (String) -> T?,
    preview: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val input = rememberTextFieldState()
    val position = input.text.toString()
    val target = resolve(position)
    val invalid = position.isNotEmpty() && target == null
    val colors = LocalRavenColors.current
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val dismiss = {
        focusManager.clearFocus()
        keyboardController?.hide()
        onDismiss()
    }
    val read: () -> Unit = {
        if (target != null) {
            dismiss()
            onSelect(target)
        }
    }
    BackHandler(onBack = dismiss)
    LaunchedEffect(focus) { focus.requestFocus() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier.weight(1f).background(colors.surface2, RavenShapes.PillShape)
                .border(1.dp, if (invalid) colors.errorFill else colors.controlStroke, RavenShapes.PillShape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                state = input,
                modifier = Modifier.weight(1f).focusRequester(focus).testTag(inputTag).semantics {
                    hintText = hint
                    if (invalid) error(hint)
                },
                inputTransformation = InputTransformation { if (!asCharSequence().all(Char::isDigit)) revertAllChanges() },
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = MaterialTheme.typography.titleMedium.tabular().copy(color = colors.inkPrimary),
                cursorBrush = SolidColor(colors.crimson),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                onKeyboardAction = { read() },
                decorator = { edit ->
                    PositionContent(position, target?.let { preview(it) }, count, hint, edit)
                },
            )
            RavenTextButton(
                text = action,
                onClick = read,
                enabled = target != null,
                size = RavenButtonSize.Small,
                trailingIcon = RavenIcons.AutoMirrored.ArrowForward,
                modifier = Modifier.testTag(actionTag),
            )
        }
        RavenIconButton(
            icon = RavenIcons.Outlined.Close,
            contentDescription = cancel,
            onClick = dismiss,
            tint = colors.inkSecondary,
            modifier = Modifier.testTag(cancelTag),
        )
    }
}

@Composable
private fun PositionContent(
    position: String,
    title: String?,
    count: Int,
    hint: String,
    edit: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val empty = position.isEmpty()
    val label = when {
        empty -> hint
        title == null -> "1–$count"
        else -> title.ifBlank { stringResource(R.string.gallery_chapter_untitled, position) }
    }
    val numberWidth = 52.dp
    Box(
        modifier = Modifier.heightIn(min = 48.dp).padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.widthIn(max = numberWidth)) { edit() }
        Text(
            text = label,
            modifier = if (empty) {
                Modifier.padding(start = 4.dp).clearAndSetSemantics {}
            } else {
                Modifier.padding(start = numberWidth + 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
            },
            color = if (!empty && title == null) colors.error else colors.inkSecondary,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
