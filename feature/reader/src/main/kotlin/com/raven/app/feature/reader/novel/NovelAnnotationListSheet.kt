@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.reader.novel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.NovelAnnotation

/** Every bookmark/highlight/note in the book, grouped by chapter, tap to jump. */
@Composable
internal fun NovelAnnotationListSheet(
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
