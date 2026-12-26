package com.raven.app.shared.reader.state

import com.raven.app.shared.reader.model.ReaderPageItem
import com.raven.app.shared.reader.model.ReaderWorkDetail

/** Data gateway for loading work metadata, chapter pages, and persisting reading progress. */
interface ReaderGateway {
    suspend fun loadWork(siteId: String, workId: String, chapterId: String? = null): ReaderWorkDetail
    suspend fun loadChapterPages(siteId: String, workId: String, chapterId: String): List<ReaderPageItem>
    suspend fun saveProgress(siteId: String, workId: String, chapterId: String, pageIndex: Int)
}
