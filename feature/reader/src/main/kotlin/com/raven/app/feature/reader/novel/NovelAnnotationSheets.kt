@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.reader.novel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.model.NovelAnnotation

/** Long-press action sheet for one paragraph selection. */
@Composable
internal fun NovelAnnotationActionSheet(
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
internal fun NovelNoteEditorSheet(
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
                placeholder = { Text("写下你的想法…") },
                maxLines = 8,
                minLines = 3,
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
