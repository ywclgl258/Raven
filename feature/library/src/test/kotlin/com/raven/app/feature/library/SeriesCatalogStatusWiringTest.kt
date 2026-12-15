package com.raven.app.feature.library

import com.raven.app.core.database.repository.unfollowSeries
import com.raven.app.core.model.InboxSourceKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * S1 wiring: the runner marks one shared [SeriesCatalogStatus] that the workbench rows read, so a
 * truncated catalogue reaches the card as [SeriesFollowCardState.CATALOG_INCOMPLETE].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesCatalogStatusWiringTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun harness(folder: String) = SeriesFollowTestHarness(mainRule.dispatcher, tempFolder.newFolder(folder))

    @Test
    fun `an incomplete catalogue marked by the runner reaches the workbench row`() = runTest {
        val h = harness("wiring")
        h.follow(1, 2, 3, 4)

        h.chapters = emptyList()
        assertTrue(h.sync().incompleteCatalog)
        val incompleteRow = h.rows.first().single()
        assertTrue(incompleteRow.catalogIncomplete)
        assertEquals(SeriesFollowCardState.CATALOG_INCOMPLETE, incompleteRow.state)

        h.chapters = (1..5).map { h.chapter(it) }
        h.sync()
        val recoveredRow = h.rows.first().single()
        assertFalse(recoveredRow.catalogIncomplete)
        assertEquals(SeriesFollowCardState.NEW_CHAPTERS, recoveredRow.state)
        assertEquals(listOf("series:chapter-5"), recoveredRow.unread.map { it.item.id })
        assertTrue(recoveredRow.unread.all { it.sourceKind == InboxSourceKind.SERIES_FOLLOW })
    }

    @Test
    fun `a re-followed work never inherits the previous follow's incomplete flag`() = runTest {
        val h = harness("wiring-refollow")
        h.follow(1, 2, 3, 4)
        h.chapters = emptyList()
        assertTrue(h.sync().incompleteCatalog)
        assertTrue(h.rows.first().single().catalogIncomplete)

        h.repository.unfollowSeries(h.site, h.seriesId)
        h.harness.nowMs += 1_000L
        h.chapters = (1..4).map { h.chapter(it) }
        h.follow(1, 2, 3, 4)

        val refollowed = h.rows.first().single()
        assertFalse(refollowed.catalogIncomplete)
        assertEquals(SeriesFollowCardState.UP_TO_DATE, refollowed.state)
    }
}
