package com.raven.app.feature.library

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** S1: observeRows must offer continuing the real unfinished chapter, never the new chapter. */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesFollowResumeRowsTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun harness(folder: String) = SeriesFollowTestHarness(mainRule.dispatcher, tempFolder.newFolder(folder))

    /** Follows five chapters, then a real sync brings the sixth through the inbox. */
    private suspend fun SeriesFollowTestHarness.seedFiveChaptersWithSixth() {
        follow(1, 2, 3, 4, 5)
        chapters = (1..6).map { chapter(it) }
        assertEquals(1, sync().newlyDiscovered)
    }

    @Test
    fun `unfinished third chapter plus new sixth chapter resumes page 12 and keeps the new chapter unread`() = runTest {
        val h = harness("resume-new")
        h.seedFiveChaptersWithSixth()
        h.saveProgress(chapterIndex = 3, page = 12)

        val row = h.rows.first().single()

        assertEquals(SeriesFollowCardState.NEW_CHAPTERS, row.state)
        assertEquals("series:chapter-3", row.unfinished?.mediaId)
        assertEquals(12, row.unfinished?.currentPage)
        assertEquals("series:chapter-6", row.nextUnread?.item?.id)
    }

    @Test
    fun `an unfinished third chapter with no new chapters still offers continue`() = runTest {
        val h = harness("resume-only")
        h.follow(1, 2, 3, 4, 5)
        h.saveProgress(chapterIndex = 3, page = 12)

        val row = h.rows.first().single()

        assertEquals(SeriesFollowCardState.UP_TO_DATE, row.state)
        assertEquals("series:chapter-3", row.unfinished?.mediaId)
        assertNull(row.nextUnread)
    }

    @Test
    fun `a completed latest chapter never falls back to an older unfinished one`() = runTest {
        val h = harness("resume-completed")
        h.seedFiveChaptersWithSixth()
        h.saveProgress(chapterIndex = 3, page = 12)
        h.saveProgress(chapterIndex = 5, page = 40, completed = true, updatedAt = h.harness.nowMs + 10)

        val row = h.rows.first().single()

        assertNull(row.unfinished)
        assertEquals("series:chapter-6", row.nextUnread?.item?.id)
    }

    @Test
    fun `history from another site with the same series id never resumes this follow`() = runTest {
        val h = harness("resume-cross-site")
        h.seedFiveChaptersWithSixth()
        h.saveProgress(chapterIndex = 3, page = 12, at = com.raven.app.core.model.SiteId.NHENTAI)

        val row = h.rows.first().single()

        assertNull(row.unfinished)
        assertEquals("series:chapter-6", row.nextUnread?.item?.id)
    }

    @Test
    fun `an unrelated work on the same site never resumes this follow`() = runTest {
        val h = harness("resume-other-work")
        h.follow(1, 2, 3, 4, 5)
        h.saveProgress(chapterIndex = 3, page = 12, series = "other-series")

        val row = h.rows.first().single()

        assertNull(row.unfinished)
        assertFalse(row.catalogIncomplete)
        assertTrue(h.unread().isEmpty())
    }
}
