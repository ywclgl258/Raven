package com.raven.app.feature.library

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.download.BatchEnqueueProgress
import com.raven.app.core.media.download.DownloadNetworkPolicy
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadsTagSnapshotTest {
    @Test
    fun projectionSeparatesGroupTotalsSiteScopeAndVisibleRows() {
        val tags = listOf(TagRef("a", "A", "tag"), TagRef("b", "B", "tag"))
        val rows = DownloadStatus.entries.mapIndexed { index, status ->
            sampleDownload(
                "key-$index", status = status, groupName = if (index % 2 == 0) " X " else "",
                totalBytes = 5L, errorCategory = DownloadErrorCategory.STORAGE,
            ).copy(tags = if (index % 2 == 0) tags else tags.take(1))
        } + listOf(
            sampleDownload("pinned", status = DownloadStatus.COMPLETED, groupName = "Y", totalBytes = 7L)
                .copy(pinnedKeep = true),
            sampleDownload("foreign", siteId = SiteId.LINOVELIB, groupName = "X", totalBytes = 13L),
        )
        val index = buildTagIndex(rows, emptyMap(), TagDictionary(emptyMap()))
        val groups = listOf("X", "Y")
        for (tab in DownloadStatusTab.entries) for (all in listOf(true, false)) {
            val controls = DownloadsControls(selectedTab = tab, siteFilter = SiteId.NHENTAI)
            val source = DownloadsSources(rows, DownloadNetworkPolicy(), BatchEnqueueProgress(), controls)
            for (group in listOf(null, "X")) {
                val selected = setOf("tag:a", "tag:b")
                val expected = source.kotlinProjection(groups, group, index, selected, all)
                assertEquals(8, expected.total)
                assertEquals(1, expected.pinned)
                assertEquals(5L, expected.cleanableBytes)
                assertEquals(12L, expected.completedBytes)
                assertEquals(true, expected.storageError)
                assertEquals(DownloadGroupSummary("X", 5, 1, 33L), expected.summaries.first())
                if (RustParsers.available) assertEquals(expected, source.nativeProjection(groups, group, index, selected, all))
            }
        }
    }

    @Test
    fun allDownloadOrdersMatchAcrossTiesProgressAndMissingLengths() {
        val rows = List(48) { index ->
            sampleDownload("key-$index").copy(
                title = listOf("第10章", "第2章", "B", "b", "第02章", "")[index % 6],
                createdAt = (index % 3).toLong(), updatedAt = (index % 7).toLong(),
                priority = index % 5, downloadedBytes = index.toLong(), totalBytes = 5L.takeIf { index % 2 == 0 },
                completedUnits = index % 3, totalUnits = index % 4, progressFraction = index / 100f,
                status = if (index % 5 == 0) DownloadStatus.COMPLETED
                    else DownloadStatus.DOWNLOADING,
            )
        }
        for (sort in DownloadSort.entries) {
            val expected = kotlinDownloadOrder(rows, sort)
            assertEquals(sort.name, expected, sortDownloads(rows, sort))
            if (RustParsers.available) assertEquals(sort.name, expected, nativeDownloadOrder(rows, sort))
        }
    }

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
