package com.raven.app.core.database

import com.raven.app.core.database.domain.SmartShelfEvaluator
import com.raven.app.core.database.domain.readingHistoryByWork
import com.raven.app.core.database.domain.rustCatalog
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import org.junit.Assert.assertEquals
import org.junit.Test

class SmartShelfEvaluatorTest {

    private val now = 100L * 24L * 60L * 60L * 1000L
    private val dayMs = 24L * 60L * 60L * 1000L

    @Test
    fun `evaluates UNFINISHED, OFFLINE_UNSEEN, and RECENT with filters`() {
        val watchUnfinished = WatchProgress(
            siteId = SiteId.R34V,
            mediaId = "v-unfinished",
            url = "https://rule34video.com/video/1/",
            title = "Ongoing Video",
            positionMs = 60_000L,
            durationMs = 300_000L,
            updatedAt = now - dayMs,
        )
        val watchFinished = WatchProgress(
            siteId = SiteId.R34V,
            mediaId = "v-finished",
            url = "https://rule34video.com/video/2/",
            title = "Finished Video",
            positionMs = 295_000L,
            durationMs = 300_000L,
            updatedAt = now - 2 * dayMs,
        )
        val readingUnfinished = ReadingProgress(
            siteId = SiteId.NHENTAI,
            mediaId = "c-unfinished",
            url = "https://nhentai.net/g/10/",
            title = "Half Read Comic",
            kind = MediaKind.COMIC,
            currentPage = 10,
            totalPages = 40,
            updatedAt = now - 1000L,
        )
        val offlineCompletedUnseen = DownloadItem(
            id = "dl-offline-1",
            siteId = SiteId.EVERIA,
            mediaId = "p-offline",
            url = "https://everia.club/p1/",
            title = "Downloaded Photo Set",
            kind = DownloadKind.PHOTO,
            status = DownloadStatus.COMPLETED,
            createdAt = now - 5 * dayMs,
            updatedAt = now - 5 * dayMs,
        )
        val downloadingUnseen = DownloadItem(
            id = "dl-progress-1",
            siteId = SiteId.EVERIA,
            mediaId = "p-downloading",
            url = "https://everia.club/p2/",
            title = "Still Downloading",
            kind = DownloadKind.PHOTO,
            status = DownloadStatus.DOWNLOADING,
            createdAt = now - 3 * dayMs,
            updatedAt = now - 3 * dayMs,
        )
        val recentShelfItem = ShelfItem(
            shelfId = Shelf.WATCH_LATER_ID,
            siteId = SiteId.R34V,
            mediaId = "v-recent",
            url = "https://rule34video.com/video/4/",
            kind = MediaKind.VIDEO,
            title = "Added Yesterday",
            addedAt = now - dayMs,
        )
        val staleFavorite = FavoriteItem(
            siteId = SiteId.R34V,
            targetId = "v-stale",
            kind = FavoriteKind.VIDEO,
            title = "Old Favorite",
            url = "https://rule34video.com/video/5/",
            addedAt = now - 45 * dayMs,
        )
        val tagFavoriteIgnored = FavoriteItem(
            siteId = SiteId.R34V,
            targetId = "tag-3d",
            kind = FavoriteKind.TAG,
            title = "3D",
            url = "https://rule34video.com/tags/3d/",
            addedAt = now - dayMs,
        )
        val localUnseen = ShelfItem(
            shelfId = Shelf.WATCH_LATER_ID,
            siteId = SiteId.LOCAL,
            mediaId = "local-cbz-1",
            url = "ravenlocal://abcd",
            kind = MediaKind.COMIC,
            title = "Imported CBZ",
            addedAt = now - 40 * dayMs,
        )

        val catalog = SmartShelfEvaluator.buildCatalog(
            watchProgress = listOf(watchUnfinished, watchFinished),
            readingProgress = listOf(readingUnfinished),
            favorites = listOf(staleFavorite, tagFavoriteIgnored),
            shelfItems = listOf(recentShelfItem, localUnseen),
            downloads = listOf(offlineCompletedUnseen, downloadingUnseen),
        )

        // UNFINISHED: includes readingUnfinished & watchUnfinished, excludes watchFinished.
        val unfinished = SmartShelfEvaluator.evaluate(
            SmartShelf(id = "s1", name = "Unfinished", rule = SmartShelfRule.UNFINISHED),
            catalog,
            now = now,
        )
        assertEquals(listOf("c-unfinished", "v-unfinished"), unfinished.map { it.mediaId })

        // UNFINISHED filtered by VIDEO
        val unfinishedVideos = SmartShelfEvaluator.evaluate(
            SmartShelf(
                id = "s2",
                name = "Unfinished Video",
                rule = SmartShelfRule.UNFINISHED,
                mediaKindFilter = MediaKind.VIDEO,
            ),
            catalog,
            now = now,
        )
        assertEquals(listOf("v-unfinished"), unfinishedVideos.map { it.mediaId })

        // OFFLINE_UNSEEN: completed download + local unseen, excludes downloading
        val offlineUnseen = SmartShelfEvaluator.evaluate(
            SmartShelf(id = "s3", name = "Offline", rule = SmartShelfRule.OFFLINE_UNSEEN),
            catalog,
            now = now,
        )
        assertEquals(listOf("p-offline", "local-cbz-1"), offlineUnseen.map { it.mediaId })

        // RECENT (last 30 days): ordered by addedAt DESC, excludes stale (>30d) & tag favorite
        val recent = SmartShelfEvaluator.evaluate(
            SmartShelf(id = "s4", name = "Recent", rule = SmartShelfRule.RECENT),
            catalog,
            now = now,
        )
        assertEquals(listOf("v-recent", "p-downloading", "p-offline"), recent.map { it.mediaId })

        // RECENT filtered by siteIdFilter = EVERIA
        val recentEveria = SmartShelfEvaluator.evaluate(
            SmartShelf(
                id = "s5",
                name = "Recent Everia",
                rule = SmartShelfRule.RECENT,
                siteIdFilter = SiteId.EVERIA,
            ),
            catalog,
            now = now,
        )
        assertEquals(listOf("p-downloading", "p-offline"), recentEveria.map { it.mediaId })
    }

    @Test
    fun `combination filters match all included tags and reject any excluded tag`() {
        val site = SiteId.EHENTAI
        val favorite = FavoriteItem(site, "work", FavoriteKind.COMIC, "Work", "", addedAt = now)
        val catalog = SmartShelfEvaluator.buildCatalog(
            watchProgress = emptyList(),
            readingProgress = emptyList(),
            favorites = listOf(favorite),
            shelfItems = emptyList(),
            downloads = emptyList(),
            cachedTags = mapOf(
                "${site.value}:work" to listOf(TagRef("space_opera", namespace = "genre"), TagRef("full-color")),
            ),
        )
        val entry = catalog.single().copy(isOffline = true, completed = true)
        val spec = SmartShelfFilterSpec(
            includeTags = listOf("Genre: Space Opera", "full color"),
            excludeTags = listOf("monochrome"),
            siteIds = listOf("ehentai"),
            mediaKinds = listOf("COMIC"),
            offlineOnly = true,
            completedState = "COMPLETED",
            updatedWithinDays = 2,
        )
        val shelf = SmartShelf("combined", "Combined", SmartShelfRule.UNFINISHED, filterSpec = spec)
        val alternatives = listOf(
            entry.copy(mediaId = "wrong-site", siteId = SiteId.NHENTAI),
            entry.copy(mediaId = "wrong-kind", kind = MediaKind.PHOTO),
            entry.copy(mediaId = "online", isOffline = false),
            entry.copy(mediaId = "unfinished", completed = false),
            entry.copy(mediaId = "stale", lastActivityAt = now - 3 * dayMs),
            entry.copy(mediaId = "missing-tag", tags = entry.tags.take(1)),
            entry.copy(mediaId = "excluded-tag", tags = entry.tags + TagRef("MONOCHROME")),
        )

        assertEquals(listOf(entry), SmartShelfEvaluator.evaluate(shelf, alternatives + entry, now))
    }

    @Test
    fun `explicit unrestricted filter previews the full count beyond the detail limit`() {
        val catalog = List(SmartShelfEvaluator.MAX_RESULTS + 1) { index ->
            SmartShelfEntry(SiteId.EHENTAI, "work-$index", "", "Work", kind = MediaKind.COMIC)
        }
        val unrestricted = SmartShelf(
            id = "all",
            name = "All",
            rule = SmartShelfRule.UNFINISHED,
            filterSpec = SmartShelfFilterSpec(completedState = "ANY"),
        )

        assertEquals(catalog.size, SmartShelfEvaluator.countMatches(unrestricted, catalog, now))
        assertEquals(SmartShelfEvaluator.MAX_RESULTS, SmartShelfEvaluator.evaluate(unrestricted, catalog, now).size)
        assertEquals(0, SmartShelfEvaluator.countMatches(unrestricted.copy(filterSpec = SmartShelfFilterSpec()), catalog, now))
    }

    @Test
    fun nativeCatalogPreservesEveryFieldAndSourceTie() {
        val sites = listOf(SiteId.LOCAL, SiteId.ASMR100, SiteId.NHENTAI, SiteId.MANGACOPY)
        val shelves = List(184) { i ->
            ShelfItem(
                "s", sites[i % sites.size], "同名-\uD83C\uDF19-${i / 4}", "shelf-$i",
                MediaKind.COMIC, if (i % 2 == 0) " " else "shelf $i", "image-$i", addedAt = i % 4L,
            )
        }
        val favorites = shelves.mapIndexed { i, s ->
            FavoriteItem(
                siteId = s.siteId, targetId = s.mediaId, kind = if (i % 3 == 0) FavoriteKind.TAG else FavoriteKind.COMIC,
                title = "fav-$i", url = "link-$i", addedAt = i % 3L,
            )
        }
        val watches = shelves.mapIndexed { i, s ->
            WatchProgress(
                s.siteId, s.mediaId, "", "w$i", if (i % 2 == 0) "" else "watch-$i",
                positionMs = listOf(-1L, 0L, 1L, 40_000L, 85_000L, Long.MAX_VALUE)[i % 6],
                durationMs = listOf(-1L, 0L, 40_000L, 60_000L, Long.MAX_VALUE)[i % 5],
                updatedAt = i % 9L, completed = i % 7 == 0, quality = if (i % 3 == 0) "track:2" else null,
            )
        }
        val chapters = shelves.filterIndexed { i, _ -> i % 3 == 0 }.flatMapIndexed { i, s ->
            val first = ReadingProgress(
                s.siteId, s.mediaId + ":1", "a", "第一章", "cover", MediaKind.SERIAL_COMIC, 1, 2,
                updatedAt = 6, seriesId = s.mediaId, seriesTitle = "书籍 $i", seriesUrl = "series-$i",
            )
            listOf(
                first, first.copy(
                    mediaId = s.mediaId + ":2", currentPage = 2, totalPages = if (i % 2 == 0) 0 else 2,
                    coverUrl = "", seriesId = null, seriesTitle = null, seriesUrl = null, completed = true,
                ),
            )
        }
        val downloads = shelves.mapIndexed { i, s ->
            DownloadItem(
                "task-$i", s.siteId, s.mediaId, if (i % 2 == 0) "" else "task-$i", " ", "file-$i",
                DownloadKind.COMIC, DownloadStatus.entries[i % DownloadStatus.entries.size],
                createdAt = i % 5L, updatedAt = 8,
            )
        }
        val tags = shelves.associate { it.compositeKey to listOf(TagRef(it.mediaId, namespace = "tag")) }
        val works = chapters.readingHistoryByWork()
        val tasks = downloads + downloads.reversed().map { it.copy(id = "other-" + it.id, status = DownloadStatus.PAUSED) }
        for (saved in listOf(shelves, emptyList())) {
            for (progress in listOf(watches, emptyList())) {
                val expected = SmartShelfEvaluator.kotlinCatalog(progress, works, favorites, saved, tasks, tags)
                assertEquals(expected, requireNotNull(rustCatalog(progress, works, favorites, saved, tasks, tags)))
                assertEquals(expected, SmartShelfEvaluator.buildCatalog(progress, chapters, favorites, saved, tasks, tags))
            }
        }
    }

    @Test
    fun largeCatalogUsesNativeFrameAndReturnsStableUncappedResults() {
        val prefix = "a".repeat(540)
        val items = List(4096) { ShelfItem("s", SiteId.LOCAL, prefix + it, "", MediaKind.NOVEL, "书 $it", addedAt = now) }
        val actual = requireNotNull(rustCatalog(emptyList(), emptyList(), emptyList(), items, emptyList(), emptyMap()))
        assertEquals(items.map { it.mediaId }, actual.map { it.mediaId })
        val shelf = SmartShelf("s", "recent", SmartShelfRule.RECENT)
        assertEquals(items.size, SmartShelfEvaluator.countMatches(shelf, actual, now))
        assertEquals(actual.take(500), SmartShelfEvaluator.evaluate(shelf, actual, now))
    }

    @Test
    fun overflowingFrameDoesNotReturnAPartialCatalog() {
        val large = ShelfItem("s", SiteId.LOCAL, "k".repeat(32_768), "", MediaKind.COMIC, "first")
        val rows = List(512) { large } + large.copy(mediaId = "tail", title = "last")
        assertEquals(null, rustCatalog(emptyList(), emptyList(), emptyList(), rows, emptyList(), emptyMap()))
        val catalog = SmartShelfEvaluator.buildCatalog(emptyList(), emptyList(), emptyList(), rows, emptyList())
        assertEquals(listOf("first", "last"), catalog.map { it.title })
    }

    @Test
    fun refusedEncodingKeepsTheWholeCatalog() {
        val items = listOf("first", "\uD800", "last").map { ShelfItem("s", SiteId.LOCAL, it, "", MediaKind.NOVEL, it) }
        assertEquals(null, rustCatalog(emptyList(), emptyList(), emptyList(), items, emptyList(), emptyMap()))
        val catalog = SmartShelfEvaluator.buildCatalog(emptyList(), emptyList(), emptyList(), items, emptyList())
        assertEquals(items.map { it.mediaId }, catalog.map { it.mediaId })
    }
}
