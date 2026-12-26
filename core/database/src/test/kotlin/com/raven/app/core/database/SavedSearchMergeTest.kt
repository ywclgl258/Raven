package com.raven.app.core.database

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.deleteSavedSearch
import com.raven.app.core.database.repository.kotlinSearchMerge
import com.raven.app.core.database.repository.nativeSearchMerge
import com.raven.app.core.database.repository.recordSavedSearchResults
import com.raven.app.core.database.repository.saveSavedSearch
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class SavedSearchMergeTest {
    private val sites = listOf(SiteId.NHENTAI, SiteId.HITOMI, SiteId.JMCOMIC, SiteId.EVERIA)

    @Test
    fun nativeDismissalsSurviveRepeatedSyncUntilTheSourceIsDeleted() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val repo = SubscriptionRepository(transactionRunner = runner)
            val site = sites.first()
            val search = repo.saveSavedSearch(SavedSearch("id", "label", siteIds = listOf(site)))
            val item = MediaItem(site, "series:old", "", MediaKind.COMIC, "book")
            repo.recordSavedSearchResults(search, setOf(site), listOf(item), 1L)
            val entry = repo.observeInbox().first().single()
            repo.dismissInboxItem(entry)
            assertTrue(repo.observeInbox().first().isEmpty())

            val reopened = SubscriptionRepository(transactionRunner = runner)
            val kind = InboxSourceKind.SAVED_SEARCH
            assertEquals(setOf(item.compositeKey), reopened.dismissedInboxKeys(kind, search.id))
            assertTrue(reopened.dismissedInboxKeys(kind, "other").isEmpty())
            assertEquals(0 to false, reopened.recordSavedSearchResults(search, setOf(site), listOf(item), 2L))
            assertTrue(reopened.observeInbox().first().isEmpty())
            reopened.deleteSavedSearch(search.id)
            assertTrue(reopened.dismissedInboxKeys(kind, search.id).isEmpty())
        }
    }

    @Test
    fun emptyResponsesAndDismissedResultsProveSeparateBaselines() {
        val row = SavedSearch("id", "label", siteIds = sites, lastCheckedAt = 8).toEntity()
        val accepted = sites.take(3).toSet()
        val known = listOf(sites[0].value + ":old")
        val dismissed = setOf(sites[1].value + ":series:old")
        val items = sites.map { MediaItem(it, "series:new", "", MediaKind.COMIC, it.value) }
        val results = listOf(items[0], items[0].copy(title = "duplicate"), items[1], items[3])
        val merge = row.kotlinSearchMerge(accepted, known, dismissed, results, 1)
        assertEquals(2 to true, merge.outcome)
        assertEquals(items.take(2), merge.entries.map { it.item })
        assertEquals(listOf(1L, 0L), merge.entries.map { it.discoveredAt })
        assertEquals(8L, merge.search.lastCheckedAt)
        assertEquals(sites.take(3).map { it.value }, merge.search.baselinedSiteIds)
        if (RustParsers.available) {
            assertEquals(merge, checkNotNull(row.nativeSearchMerge(accepted, known, dismissed, results, 1)))
        }
    }

    @Test
    fun compareCompleteMergeResultsAcrossPartialSiteResponses() {
        val random = Random(513)
        fun subset() = sites.filter { random.nextBoolean() }
        repeat(128) { iteration ->
            val targets = subset().ifEmpty { listOf(sites.first()) }
            val row = SavedSearch(
                "id", "label", siteIds = targets, baselinedSiteIds = subset(),
                lastCheckedAt = if (random.nextBoolean()) random.nextLong(100) else null,
            ).toEntity()
            val succeeded = subset().toSet()
            val items = List(random.nextInt(90)) { index ->
                MediaItem(sites.random(random), "a:章:${random.nextInt(8)}", "", MediaKind.COMIC, "item $index")
            }
            val known = items.shuffled(random).take(7).map { it.compositeKey }
            val dismissed = items.shuffled(random).take(5).map { it.compositeKey }.toSet()
            val now = listOf(Long.MIN_VALUE, 0L, 1L, 100L, Long.MAX_VALUE).random(random)
            val expected = row.kotlinSearchMerge(succeeded, known, dismissed, items, now)
            val keys = expected.entries.map { it.item.compositeKey }
            assertEquals(keys.distinct(), keys)
            assertEquals(emptySet<String>(), keys.intersect(known + dismissed))
            if (RustParsers.available) {
                assertEquals(
                    "case $iteration", expected,
                    checkNotNull(row.nativeSearchMerge(succeeded, known, dismissed, items, now)),
                )
            }
        }
    }
}
