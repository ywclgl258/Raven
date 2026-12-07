package com.raven.app.core.sitespi

import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail

interface NovelSource {
    suspend fun loadNovelDetail(url: String): NovelDetail
    suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent
    suspend fun loadVolumeChapters(volumeUrl: String): List<NovelChapterRef> = emptyList()
}
