package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope

/**
 * Streams completed offline downloads for the active site into the reader UI state so the
 * chapter sheet can show per-chapter download badges and the 已下载 filter without a query per
 * chapter. Mirrors [ReaderChapterReadState]; absent when the download gateway is not wired.
 */
internal class ReaderChapterDownloads(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteId: SiteId,
    private val isInvalidSiteId: Boolean,
    private val gateway: GalleryDownloadGateway?,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
) {
    fun observe() {
        val gateway = gateway ?: return
        if (isInvalidSiteId) return
        observeCompletedChapterDownloads(scope, dispatchers, gateway, siteId) { completed ->
            update { it.copy(downloadedChapterIds = completed) }
        }
    }
}
