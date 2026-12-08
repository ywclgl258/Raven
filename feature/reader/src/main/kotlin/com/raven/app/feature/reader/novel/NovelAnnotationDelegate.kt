package com.raven.app.feature.reader.novel

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.NovelAnnotationRepository
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Bookmark / highlight / note actions for the novel reader: long-press targets, the note editor,
 * colour edits, deletes, and the chapter jump used by the annotation list sheet.
 */
internal class NovelAnnotationDelegate(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val repository: NovelAnnotationRepository?,
    private val siteId: SiteId,
    private val mediaId: String,
    private val state: () -> NovelReaderUiState,
    private val update: ((NovelReaderUiState) -> NovelReaderUiState) -> Unit,
    private val loadChapter: (String, String?) -> Unit,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    fun observe() {
        val repo = repository ?: return
        scope.launch {
            repo.observeForBook(siteId, mediaId).collectLatest { rows ->
                update { it.copy(annotations = rows) }
            }
        }
    }

    fun openTarget(selection: NovelSelection) = update { it.copy(annotationTarget = selection, annotationEditing = null) }

    fun dismissTarget() = update { it.copy(annotationTarget = null) }

    /** Bookmark toggle for a whole paragraph; removes the bookmark when one already exists. */
    fun toggleBookmark(selection: NovelSelection) {
        val existing = paragraphBookmark(selection.blockIndex)
        if (existing != null) {
            remove(existing)
            post("已移除书签")
        } else {
            save(
                NovelAnnotation(
                    id = NovelAnnotation.ID_UNASSIGNED, siteId = siteId, mediaId = mediaId,
                    chapterId = chapterId(), chapterTitle = chapterTitle(), chapterIndex = chapterIndex(),
                    blockIndex = selection.blockIndex, startOffset = NovelAnnotation.NO_SPAN, endOffset = NovelAnnotation.NO_SPAN,
                    textExcerpt = selection.excerpt, createdAt = clockMs(), updatedAt = clockMs(),
                ),
            )
            post("已添加书签")
        }
        dismissTarget()
    }

    /** Highlight with the given colour; tapping the same span with a new colour recolours it. */
    fun highlight(selection: NovelSelection, color: String) {
        val existing = overlappingHighlight(selection)
        save(
            (existing ?: newAnnotation(selection)).copy(
                startOffset = selection.startOffset, endOffset = selection.endOffset,
                textExcerpt = selection.excerpt, color = color, updatedAt = clockMs(),
            ),
        )
        post("已高亮所选文字")
        dismissTarget()
    }

    fun openNoteEditor(selection: NovelSelection, color: String) = update {
        it.copy(
            annotationTarget = null,
            noteEditor = NovelNoteDraft(target = selection, existing = overlappingHighlight(selection), text = "", color = color),
        )
    }

    fun editNote(annotation: NovelAnnotation) = update {
        it.copy(showAnnotationsSheet = false, noteEditor = NovelNoteDraft(target = null, existing = annotation, text = annotation.note.orEmpty(), color = annotation.color ?: DEFAULT_NOVEL_HIGHLIGHT_COLOR))
    }

    fun updateNoteText(text: String) = update { state ->
        state.noteEditor?.let { state.copy(noteEditor = it.copy(text = text)) } ?: state
    }

    fun updateNoteColor(color: String) = update { state ->
        state.noteEditor?.let { state.copy(noteEditor = it.copy(color = color)) } ?: state
    }

    fun saveNote() {
        val draft = state().noteEditor ?: return
        val text = draft.text.trim().take(NovelAnnotation.MAX_NOTE_LENGTH)
        if (text.isEmpty()) {
            post("笔记内容不能为空")
            return
        }
        val target = draft.target
        val base = draft.existing ?: target?.let { newAnnotation(it) }
        if (base == null) {
            closeNoteEditor()
            return
        }
        save(
            base.copy(
                note = text, color = draft.color, updatedAt = clockMs(),
                startOffset = target?.startOffset ?: base.startOffset,
                endOffset = target?.endOffset ?: base.endOffset,
                textExcerpt = target?.excerpt ?: base.textExcerpt,
            ),
        )
        closeNoteEditor()
        post("已保存笔记")
    }

    fun deleteNote(draft: NovelNoteDraft) {
        draft.existing?.let(::remove)
        closeNoteEditor()
        post("已删除笔记")
    }

    fun delete(annotation: NovelAnnotation) {
        remove(annotation)
        post(if (annotation.isBookmark()) "已移除书签" else "已删除标注")
    }

    fun closeNoteEditor() = update { it.copy(noteEditor = null) }

    fun setAnnotationsSheetVisible(visible: Boolean) = update { it.copy(showAnnotationsSheet = visible) }

    fun clearMessage() = update { it.copy(actionMessage = null) }

    /** Jumps to an annotation: switches chapter when needed, then scrolls the block into view. */
    fun jumpTo(annotation: NovelAnnotation, chapterUrl: String? = null) {
        update { it.copy(showAnnotationsSheet = false) }
        val token = clockMs()
        val target = NovelJumpTarget(annotation.chapterId, annotation.blockIndex, annotation.startOffset, token)
        val current = state().content
        if (current != null && current.chapterId == annotation.chapterId) {
            update { it.copy(jumpTarget = target, initialBlockIndex = annotation.blockIndex) }
        } else {
            val url = (chapterUrl ?: resolveChapterUrl(annotation.chapterId)) ?: run {
                post("该章节尚未缓存，无法跳转")
                return
            }
            update { it.copy(jumpTarget = target, initialBlockIndex = annotation.blockIndex) }
            loadChapter(url, annotation.chapterId)
        }
    }

    fun consumeJump() = update { it.copy(jumpTarget = null) }

    private fun save(annotation: NovelAnnotation) {
        val repo = repository ?: return
        scope.launch {
            // User-initiated annotation: honour it even in incognito (mirrors SearchHistoryRepository).
            val savedId = withContext(dispatchers.io) { repo.upsert(annotation, bypassIncognito = true) }
            if (savedId == NovelAnnotation.ID_UNASSIGNED) {
                update { it.copy(actionMessage = "书签或笔记保存失败，请重试") }
            }
        }
    }

    private fun remove(annotation: NovelAnnotation) {
        val repo = repository ?: return
        if (annotation.id == NovelAnnotation.ID_UNASSIGNED) return
        scope.launch { withContext(dispatchers.io) { repo.delete(annotation.id) } }
    }

    private fun newAnnotation(selection: NovelSelection): NovelAnnotation = NovelAnnotation(
        id = NovelAnnotation.ID_UNASSIGNED, siteId = siteId, mediaId = mediaId,
        chapterId = chapterId(), chapterTitle = chapterTitle(), chapterIndex = chapterIndex(),
        blockIndex = selection.blockIndex, startOffset = selection.startOffset, endOffset = selection.endOffset,
        textExcerpt = selection.excerpt, color = DEFAULT_NOVEL_HIGHLIGHT_COLOR,
        createdAt = clockMs(), updatedAt = clockMs(),
    )

    private fun paragraphBookmark(blockIndex: Int): NovelAnnotation? = state().annotations
        .firstOrNull { it.blockIndex == blockIndex && it.chapterId == chapterId() && it.isBookmark() }

    private fun overlappingHighlight(selection: NovelSelection): NovelAnnotation? = state().annotations
        .firstOrNull {
            it.chapterId == chapterId() && it.blockIndex == selection.blockIndex && !it.isBookmark() &&
                it.startOffset < selection.endOffset && it.endOffset > selection.startOffset
        }

    private fun chapterId(): String = state().content?.chapterId ?: ""
    private fun chapterTitle(): String = state().content?.title ?: ""
    private fun chapterIndex(): Int {
        val chapterId = chapterId()
        val all = state().volumes.flatMap { it.chapters }
        return all.indexOfFirst { it.id == chapterId }.coerceAtLeast(0)
    }

    private fun resolveChapterUrl(chapterId: String): String? {
        val all = state().volumes.flatMap { it.chapters }
        return all.firstOrNull { it.id == chapterId }?.url
    }

    private fun post(message: String) = update { it.copy(actionMessage = message) }
}

/** Current chapter's paragraph blocks keyed by block index, for excerpt lookups. */
internal fun NovelReaderUiState.paragraphText(blockIndex: Int): String? =
    (content?.blocks?.getOrNull(blockIndex) as? NovelContentBlock.Paragraph)?.text
