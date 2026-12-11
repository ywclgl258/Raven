@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.reader.novel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenInlineBanner
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.component.RavenTextFieldOptions
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.NovelAnnotation

/** A long-press selection inside one paragraph; offsets are relative to the raw block text. */
data class NovelSelection(
    val blockIndex: Int,
    val startOffset: Int,
    val endOffset: Int,
    val excerpt: String,
)

/** One selectable highlight colour; the id is persisted on [NovelAnnotation.color]. */
data class NovelHighlightOption(val id: String, val label: String)

private val NOVEL_HIGHLIGHT_OPTIONS: List<NovelHighlightOption> = listOf(
    NovelHighlightOption("AMBER", "琥珀"),
    NovelHighlightOption("CRIMSON", "绯红"),
    NovelHighlightOption("TEAL", "青绿"),
    NovelHighlightOption("BLUE", "雾蓝"),
)

internal const val DEFAULT_NOVEL_HIGHLIGHT_COLOR: String = "AMBER"

/** Resolves a persisted colour id to a translucent reading highlight using theme tokens only. */
internal fun novelHighlightColor(id: String?, colors: RavenExtendedColors): Color = when (id) {
    "CRIMSON" -> colors.crimson.copy(alpha = 0.28f)
    "TEAL" -> colors.success.copy(alpha = 0.26f)
    "BLUE" -> colors.focusRing.copy(alpha = 0.30f)
    else -> colors.warning.copy(alpha = 0.30f)
}

/** Persisted bookmark rows use [NovelAnnotation.NO_SPAN]; highlights/notes carry a char span. */
internal fun NovelAnnotation.isBookmark(): Boolean = startOffset == NovelAnnotation.NO_SPAN

internal fun List<NovelAnnotation>.forBlock(blockIndex: Int): List<NovelAnnotation> =
    filter { it.blockIndex == blockIndex }

/**
 * Formatted paragraph plus the mapping needed to convert between raw-text offsets (persisted)
 * and display offsets (rendered). Leading whitespace is stripped before the full-width indent.
 */
internal data class NovelFormattedParagraph(
    val text: String,
    val prefixStart: Int,
    val indentLength: Int,
    val contentLength: Int,
)

private const val FULL_WIDTH_SPACE = '\u3000'

internal fun buildNovelFormattedParagraph(raw: String, indentChars: Int): NovelFormattedParagraph {
    val prefixStart = raw.indexOfFirst { it != FULL_WIDTH_SPACE && !it.isWhitespace() }
        .let { if (it < 0) raw.length else it }
    val trimmed = raw.substring(prefixStart).trimEnd()
    val indentLength = indentChars.coerceIn(0, 4)
    val text = if (trimmed.isEmpty()) "" else FULL_WIDTH_SPACE.toString().repeat(indentLength) + trimmed
    return NovelFormattedParagraph(
        text = text,
        prefixStart = prefixStart,
        indentLength = if (trimmed.isEmpty()) 0 else indentLength,
        contentLength = trimmed.length,
    )
}

/** Raw offset → formatted offset, clamped to the trimmed content span. */
internal fun rawOffsetToFormatted(paragraph: NovelFormattedParagraph, rawOffset: Int): Int {
    if (paragraph.contentLength <= 0) return 0
    val clamped = rawOffset.coerceIn(paragraph.prefixStart, paragraph.prefixStart + paragraph.contentLength)
    return paragraph.indentLength + (clamped - paragraph.prefixStart)
}

/** Formatted offset → raw offset, clamped to the trimmed content span. */
internal fun formattedOffsetToRaw(paragraph: NovelFormattedParagraph, formattedOffset: Int): Int {
    if (paragraph.contentLength <= 0) return paragraph.prefixStart
    val contentOffset = (formattedOffset - paragraph.indentLength).coerceIn(0, paragraph.contentLength)
    return paragraph.prefixStart + contentOffset
}

/**
 * Converts a rendered (annotated) character range back to a raw-text selection. A zero-width
 * range (long-press without dragging) falls back to the whole paragraph so the action sheet is
 * still reachable.
 */
internal fun novelSelectionFromRendered(
    raw: String,
    paragraph: NovelFormattedParagraph,
    blockIndex: Int,
    renderedStart: Int,
    renderedEnd: Int,
    bookmarkMarkLength: Int,
): NovelSelection {
    val fStart = (renderedStart - bookmarkMarkLength).coerceAtLeast(0)
    val fEnd = (renderedEnd - bookmarkMarkLength).coerceAtLeast(0)
    var rawStart = formattedOffsetToRaw(paragraph, minOf(fStart, fEnd))
    var rawEnd = formattedOffsetToRaw(paragraph, maxOf(fStart, fEnd))
    if (rawEnd <= rawStart) {
        rawStart = paragraph.prefixStart
        rawEnd = paragraph.prefixStart + paragraph.contentLength
    }
    return NovelSelection(blockIndex, rawStart, rawEnd, novelExcerpt(raw, rawStart, rawEnd, NovelAnnotation.MAX_EXCERPT_LENGTH))
}

/** Long-press action sheet for one paragraph selection. */
@Composable
private fun NovelAnnotationActionSheet(
    target: NovelSelection,
    bookmarked: Boolean,
    onBookmark: () -> Unit,
    onHighlight: (String) -> Unit,
    onNote: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var color by remember(target) { mutableStateOf(DEFAULT_NOVEL_HIGHLIGHT_COLOR) }
    RavenBottomSheet(onDismissRequest = onDismiss, title = "标注", subtitle = "第 ${target.blockIndex + 1} 段") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            NovelExcerptLine(target.excerpt)
            NovelHighlightColorRow(selectedColor = color, onSelect = { color = it })
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RavenSecondaryButton(text = if (bookmarked) "移除书签" else "添加书签", onClick = onBookmark, modifier = Modifier.fillMaxWidth())
                RavenSecondaryButton(text = "高亮所选文字", onClick = { onHighlight(color) }, modifier = Modifier.fillMaxWidth())
                RavenSecondaryButton(text = "添加笔记", onClick = { onNote(color) }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** Note editor for a new annotation or an existing one. */
@Composable
private fun NovelNoteEditorSheet(
    draft: NovelNoteDraft,
    onTextChange: (String) -> Unit,
    onColorChange: (String) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    RavenBottomSheet(onDismissRequest = onDismiss, title = if (draft.existing != null) "编辑笔记" else "添加笔记") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            draft.target?.let { NovelExcerptLine(it.excerpt) }
            RavenTextField(
                value = draft.text,
                onValueChange = onTextChange,
                modifier = Modifier.fillMaxWidth(),
                options = RavenTextFieldOptions(
                    placeholder = { Text("写下你的想法…") },
                    maxLines = 8,
                    minLines = 3,
                ),
            )
            NovelHighlightColorRow(selectedColor = draft.color, onSelect = onColorChange)
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RavenSecondaryButton(text = "保存", onClick = onSave, modifier = Modifier.fillMaxWidth())
                if (draft.existing != null) {
                    RavenTextButton(text = "删除笔记", onClick = onDelete, modifier = Modifier.padding(top = 2.dp), accent = false)
                }
            }
        }
    }
}

/** Mounts every annotation overlay (long-press sheet, note editor, list sheet, transient banner). */
@Composable
internal fun NovelAnnotationSheets(uiState: NovelReaderUiState, actions: NovelReaderActions) {
    uiState.annotationTarget?.let { target ->
        NovelAnnotationActionSheet(
            target = target,
            bookmarked = uiState.annotations.any { it.blockIndex == target.blockIndex && it.isBookmark() },
            onBookmark = { actions.annotationActions.toggleAnnotationBookmark(target) },
            onHighlight = { color -> actions.annotationActions.highlightSelection(target, color) },
            onNote = { color -> actions.annotationActions.openNoteEditor(target, color) },
            onDismiss = actions.annotationActions.dismissAnnotationTarget,
        )
    }
    uiState.noteEditor?.let { draft ->
        NovelNoteEditorSheet(
            draft = draft,
            onTextChange = actions.noteActions.updateNoteText,
            onColorChange = actions.noteActions.updateNoteColor,
            onSave = actions.noteActions.saveNote,
            onDelete = { actions.noteActions.deleteNote(draft) },
            onDismiss = actions.noteActions.closeNoteEditor,
        )
    }
    if (uiState.showAnnotationsSheet) {
        NovelAnnotationListSheet(
            annotations = uiState.annotations,
            chapterUrls = uiState.volumes.flatMap { it.chapters }.associate { it.id to it.url },
            onJump = actions.annotationActions.jumpToAnnotation,
            onEditNote = actions.annotationActions.editAnnotationNote,
            onDelete = actions.noteActions.deleteAnnotation,
            onDismiss = { actions.noteActions.setAnnotationsSheetVisible(false) },
        )
    }
    uiState.actionMessage?.let { message ->
        Box(modifier = Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
            RavenInlineBanner(
                message = message,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                action = {
                    RavenTextButton(text = "关闭", onClick = actions.noteActions.clearActionMessage, size = RavenButtonSize.Small)
                },
            )
        }
    }
}

/** Every bookmark/highlight/note in the book, grouped by chapter, tap to jump. */
@Composable
private fun NovelAnnotationListSheet(
    annotations: List<NovelAnnotation>,
    chapterUrls: Map<String, String>,
    onJump: (NovelAnnotation, String?) -> Unit,
    onEditNote: (NovelAnnotation) -> Unit,
    onDelete: (NovelAnnotation) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val grouped = remember(annotations) { annotations.groupBy { it.chapterTitle.ifBlank { it.chapterId } } }
    RavenBottomSheet(onDismissRequest = onDismiss, title = "书签与笔记", subtitle = "共 ${annotations.size} 条") {
        if (annotations.isEmpty()) {
            Text(
                text = "长按正文段落即可添加书签、高亮或笔记",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
                modifier = Modifier.padding(vertical = 24.dp),
            )
            return@RavenBottomSheet
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            grouped.forEach { (chapter, entries) ->
                item(key = "chapter_$chapter") {
                    Text(
                        text = chapter,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                items(entries, key = { it.id }) { annotation ->
                    NovelAnnotationRow(annotation, chapterUrls[annotation.chapterId], onJump, onEditNote, onDelete)
                }
            }
        }
    }
}

@Composable
private fun NovelAnnotationRow(
    annotation: NovelAnnotation,
    chapterUrl: String?,
    onJump: (NovelAnnotation, String?) -> Unit,
    onEditNote: (NovelAnnotation) -> Unit,
    onDelete: (NovelAnnotation) -> Unit,
) {
    RavenGroupedRow(
        title = annotation.entryTitle,
        subtitle = annotation.summaryLine(),
        showChevron = true,
        onClick = { onJump(annotation, chapterUrl) },
        modifier = Modifier.padding(horizontal = 4.dp),
        subtitleMaxLines = 2,
        trailingContent = {
            if (annotation.isNote()) {
                RavenIconButton(icon = RavenIcons.Outlined.Edit, contentDescription = "编辑笔记", onClick = { onEditNote(annotation) })
            }
            RavenIconButton(icon = RavenIcons.Outlined.Delete, contentDescription = "删除标注", onClick = { onDelete(annotation) })
        },
    )
}

/** Summary text shown under an annotation row. */
internal fun NovelAnnotation.summaryLine(): String = when {
    !note.isNullOrBlank() -> note.orEmpty()
    !textExcerpt.isNullOrBlank() -> textExcerpt.orEmpty()
    isBookmark() -> "书签"
    else -> "高亮"
}

internal val NovelAnnotation.entryTitle: String
    get() = chapterTitle.ifBlank { if (isBookmark()) "书签" else "高亮" }

internal fun NovelAnnotation.isNote(): Boolean = !note.isNullOrBlank() && !isBookmark()

/** Colour swatch row shared by the long-press sheet and the note editor. */
@Composable
private fun NovelHighlightColorRow(selectedColor: String, onSelect: (String) -> Unit) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NOVEL_HIGHLIGHT_OPTIONS.forEach { option ->
            val selected = option.id == selectedColor
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(novelHighlightColor(option.id, colors))
                        .border(if (selected) 2.dp else 0.8.dp, if (selected) colors.crimson else colors.hairline, CircleShape)
                        .semantics { role = Role.RadioButton; this.selected = selected }
                        .clickable { onSelect(option.id) },
                )
                Text(option.label, style = MaterialTheme.typography.labelSmall, color = if (selected) colors.crimson else colors.inkSecondary)
            }
        }
    }
}

/** Compact excerpt preview used in the long-press sheet and the annotation list. */
@Composable
private fun NovelExcerptLine(text: String, maxLines: Int = 3) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier.fillMaxWidth().clip(RavenShapes.ControlShape)
            .background(colors.surface2).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = text.ifBlank { "（空）" },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
