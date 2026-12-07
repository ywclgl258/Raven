package com.raven.app.feature.reader

/** Reader chapter sheet read-state, derived from history + chapter list outside the data class. */
internal val ReaderUiState.chapterPickerReadState: ChapterPickerReadState
    get() {
        val current = detail?.item ?: chapters.firstOrNull { it.id == mediaId }
            ?: return ChapterPickerReadState(progressByMediaId = readingProgressByMediaId)
        val next = findNextUnreadChapter(chapters, current, readingProgressByMediaId)
        val allDone = chapters.isNotEmpty() && chapters.all { readingProgressByMediaId[it.id]?.completed == true }
        val boundary = when {
            next != null || chapters.isEmpty() -> null
            allDone -> "全部章节已读完"
            else -> "后续章节已读完"
        }
        return ChapterPickerReadState(readingProgressByMediaId, next, boundary)
    }
