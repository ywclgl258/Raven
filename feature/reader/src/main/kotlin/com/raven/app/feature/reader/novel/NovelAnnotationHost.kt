package com.raven.app.feature.reader.novel

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenInlineBanner
import com.raven.app.core.designsystem.component.RavenTextButton

/** Mounts every annotation overlay (long-press sheet, note editor, list sheet, transient banner). */
@Composable
internal fun NovelAnnotationSheets(uiState: NovelReaderUiState, viewModel: NovelReaderViewModel) {
    uiState.annotationTarget?.let { target ->
        NovelAnnotationActionSheet(
            target = target,
            bookmarked = uiState.annotations.any { it.blockIndex == target.blockIndex && it.isBookmark() },
            onBookmark = { viewModel.toggleBookmark(target) },
            onHighlight = { color -> viewModel.highlightSelection(target, color) },
            onNote = { color -> viewModel.openNoteEditor(target, color) },
            onDismiss = viewModel::dismissAnnotationTarget,
        )
    }
    uiState.noteEditor?.let { draft ->
        NovelNoteEditorSheet(
            draft = draft,
            onTextChange = viewModel::updateNoteText,
            onColorChange = viewModel::updateNoteColor,
            onSave = viewModel::saveNote,
            onDelete = { viewModel.deleteNote(draft) },
            onDismiss = viewModel::closeNoteEditor,
        )
    }
    if (uiState.showAnnotationsSheet) {
        NovelAnnotationListSheet(
            annotations = uiState.annotations,
            chapterUrls = uiState.volumes.flatMap { it.chapters }.associate { it.id to it.url },
            onJump = { annotation, url -> viewModel.jumpToAnnotation(annotation, url) },
            onEditNote = viewModel::editAnnotationNote,
            onDelete = viewModel::deleteAnnotation,
            onDismiss = { viewModel.setAnnotationsSheetVisible(false) },
        )
    }
    uiState.actionMessage?.let { message ->
        Box(modifier = Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
            RavenInlineBanner(
                message = message,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                action = {
                    RavenTextButton(text = "关闭", onClick = viewModel::clearActionMessage, size = RavenButtonSize.Small)
                },
            )
        }
    }
}
