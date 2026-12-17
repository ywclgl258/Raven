package com.raven.app.feature.library

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.download.BatchEnqueueProgress
import com.raven.app.core.media.download.DownloadNetworkPolicy
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadsTagSnapshotTest {
    @Test
    fun `tag index falls back to download snapshot when cache is empty`() {
        val item = sampleDownload("d1").copy(tags = listOf(TagRef("snapshot", "Snapshot", "tag")))

        val fromSnapshot = buildTagIndex(listOf(item), emptyMap(), TagDictionary(emptyMap()))
        assertEquals(listOf("tag:snapshot"), fromSnapshot.options.map { it.key })
        assertEquals(listOf("tag:snapshot"), fromSnapshot.tagsByItemId.getValue("d1").map { it.key })

        val cached = mapOf("${item.siteId.value}:${item.mediaId}" to listOf(TagRef("cached", "Cached", "tag")))
        val fromCache = buildTagIndex(listOf(item), cached, TagDictionary(emptyMap()))
        assertEquals(listOf("tag:cached"), fromCache.options.map { it.key })
    }

    @Test
    fun `download search matches work url`() {
        val item = sampleDownload("d1")
        val filter = DownloadsControls(searchQuery = "/item/d1")
        val state = DownloadsSources(
            downloads = listOf(item),
            networkPolicy = DownloadNetworkPolicy(),
            batchProgress = BatchEnqueueProgress(),
            controls = filter,
        ).toUiState(
            cachedTags = emptyMap(),
            settings = AppSettings(),
            tagDictionary = TagDictionary(emptyMap()),
            siteRegistry = SiteRegistry(emptyList()),
        )

        assertEquals(listOf("d1"), state.items.map { it.id })
    }
}
