package com.raven.app.core.database

import com.raven.app.core.database.domain.SmartShelfEvaluator
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.model.BlockedTerm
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
    fun `evaluates UNFINISHED, OFFLINE_UNSEEN, and RECENT with filters and per-site blocklist`() {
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
        val blockedVideo = WatchProgress(
            siteId = SiteId.R34V,
            mediaId = "v-blocked",
            url = "https://rule34video.com/video/3/",
            title = "Secret Blocked-Term Video",
            positionMs = 30_000L,
            durationMs = 300_000L,
            updatedAt = now,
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
            watchProgress = listOf(watchUnfinished, watchFinished, blockedVideo),
            readingProgress = listOf(readingUnfinished),
            favorites = listOf(staleFavorite, tagFavoriteIgnored),
            shelfItems = listOf(recentShelfItem, localUnseen),
            downloads = listOf(offlineCompletedUnseen, downloadingUnseen),
            blockedTerms = listOf(BlockedTerm(SiteId.R34V, "blocked term", now)),
        )

        // UNFINISHED: includes readingUnfinished & watchUnfinished, excludes watchFinished & blockedVideo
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

        // Global SiteId.GLOBAL blocked terms filter across all sites in SmartShelf catalog
        val globalFilteredCatalog = SmartShelfEvaluator.buildCatalog(
            watchProgress = listOf(watchUnfinished),
            readingProgress = listOf(readingUnfinished),
            favorites = emptyList(),
            shelfItems = emptyList(),
            downloads = emptyList(),
            blockedTerms = listOf(BlockedTerm(SiteId.GLOBAL, "ongoing", now)),
        )
        assertEquals(listOf("c-unfinished"), globalFilteredCatalog.map { it.mediaId })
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
            blockedTerms = emptyList(),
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
}
