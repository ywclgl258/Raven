package com.raven.app.feature.reader.novel

import com.raven.app.core.model.NovelAnnotation

// Bookmarks / highlights / notes and reading-session hooks. Kept in their own file so
// NovelReaderViewModel stays under the 250-line budget; the delegates own the actual behavior.

internal fun NovelReaderViewModel.openAnnotationTarget(selection: NovelSelection) = annotationDelegate.openTarget(selection)
internal fun NovelReaderViewModel.dismissAnnotationTarget() = annotationDelegate.dismissTarget()
internal fun NovelReaderViewModel.toggleBookmark(selection: NovelSelection) = annotationDelegate.toggleBookmark(selection)
internal fun NovelReaderViewModel.highlightSelection(selection: NovelSelection, color: String) = annotationDelegate.highlight(selection, color)
internal fun NovelReaderViewModel.openNoteEditor(selection: NovelSelection, color: String) = annotationDelegate.openNoteEditor(selection, color)
internal fun NovelReaderViewModel.editAnnotationNote(annotation: NovelAnnotation) = annotationDelegate.editNote(annotation)
internal fun NovelReaderViewModel.updateNoteText(text: String) = annotationDelegate.updateNoteText(text)
internal fun NovelReaderViewModel.updateNoteColor(color: String) = annotationDelegate.updateNoteColor(color)
internal fun NovelReaderViewModel.saveNote() = annotationDelegate.saveNote()
internal fun NovelReaderViewModel.deleteNote(draft: NovelNoteDraft) = annotationDelegate.deleteNote(draft)
internal fun NovelReaderViewModel.deleteAnnotation(annotation: NovelAnnotation) = annotationDelegate.delete(annotation)
internal fun NovelReaderViewModel.closeNoteEditor() = annotationDelegate.closeNoteEditor()
internal fun NovelReaderViewModel.setAnnotationsSheetVisible(visible: Boolean) = annotationDelegate.setAnnotationsSheetVisible(visible)
internal fun NovelReaderViewModel.jumpToAnnotation(annotation: NovelAnnotation, chapterUrl: String?) =
    annotationDelegate.jumpTo(annotation, chapterUrl)
internal fun NovelReaderViewModel.consumeJumpTarget() = annotationDelegate.consumeJump()
internal fun NovelReaderViewModel.clearActionMessage() = annotationDelegate.clearMessage()

internal fun NovelReaderViewModel.startReadingSession() = sessionRecorder.start()
internal fun NovelReaderViewModel.stopReadingSession() = sessionRecorder.stop()
internal fun NovelReaderViewModel.onPageSettled() = sessionRecorder.onPageRead()
