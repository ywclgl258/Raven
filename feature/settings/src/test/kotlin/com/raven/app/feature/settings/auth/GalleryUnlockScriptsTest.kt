package com.raven.app.feature.settings.auth

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.feature.settings.auth.GalleryUnlockProgress.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryUnlockScriptsTest {

    private val coserHosts = listOf("img.coserslove.com")

    @Test fun challengeRecoveryAndStablePagesPublishOnlyAfterTheLastPage() {
        val site = SiteId.COSERSLOVE
        for (pages in 1..2) {
            val progress = GalleryUnlockProgress()
            for (page in 1..pages) {
                val urls = mapOf("image-$page" to null)
                assertEquals(Step.CHALLENGE, progress.discover(true, 0))
                assertEquals(Step.WAIT, progress.accept(urls, true, false))
                assertEquals(Step.EXPAND, progress.discover(false, pages))
                assertEquals(Step.WAIT, progress.accept(urls, true, true))
                assertFalse(progress.publish(site, "album", ""))
                assertEquals(if (page == pages) Step.COMPLETE else Step.NEXT, progress.accept(urls, true, false))
                if (page < pages) assertFalse(progress.publish(site, "album", ""))
            }
            assertTrue(progress.publish(site, "album", ""))
            assertEquals((1..pages).map { "image-$it" }, GalleryUnlockCache.take(site, "album")?.imageUrls)
            assertFalse(progress.publish(site, "album", ""))
        }
    }

    @Test fun badPaginationAndCancellationIgnoreLateCallbacksAndRetryStartsClean() {
        val site = SiteId.COSERSLOVE
        val broken = GalleryUnlockProgress()
        assertEquals(Step.INVALID_PAGINATION, broken.discover(false, 0))
        val cancelled = GalleryUnlockProgress()
        cancelled.discover(false, 2)
        assertEquals(Step.NEXT, cancelled.accept(mapOf("first" to null), true, false))
        cancelled.close()
        for (attempt in listOf(broken, cancelled)) {
            assertEquals(Step.WAIT, attempt.discover(false, 2))
            assertEquals(Step.WAIT, attempt.accept(mapOf("late" to null), true, false))
            assertFalse(attempt.publish(site, "album", ""))
            assertEquals(null, GalleryUnlockCache.peek(site, "album"))
        }
        val retry = GalleryUnlockProgress()
        assertEquals(Step.EXPAND, retry.discover(false, 1))
        assertEquals(Step.COMPLETE, retry.accept(mapOf("clean" to null), true, false))
        assertTrue(retry.publish(site, "album", ""))
        assertEquals(listOf("clean"), GalleryUnlockCache.take(site, "album")?.imageUrls)
    }

    @Test fun onlyStableExpandedPagesWithNewImagesCanAdvance() {
        val previous = setOf("first")
        val complete = setOf("first", "second")
        fun canAdvance(items: Set<String>, stable: Boolean = true, pending: Boolean = false) =
            canCommitUnlockPage(previous, items, stable, pending)
        assertFalse(canAdvance(emptySet()))
        assertFalse(canAdvance(previous))
        assertFalse(canAdvance(complete, stable = false))
        assertFalse(canAdvance(complete, pending = true))
        assertTrue(canAdvance(complete))
    }

    @Test fun collectorReportsPendingExpansionInsteadOfAcceptingOnlyThePreview() {
        val collect = GalleryUnlockScripts.collect(coserHosts)
        assertTrue(collect.contains("pending:"))
        assertTrue(collect.contains("[data-reading-button]"))
        assertTrue(collect.contains("继续阅读"))
        assertTrue(collect.contains("aria-busy"))
    }

    @Test
    fun `collector prefers article wrappers then falls back to media hosts`() {
        val script = GalleryUnlockScripts.collect(coserHosts)

        assertTrue(script.contains("main article[data-photo-index]"))
        assertTrue(script.contains("\"img.coserslove.com\""))
        assertTrue(script.contains("hosts.indexOf(host)"))
    }

    @Test
    fun `collector without media hosts matches any https image`() {
        val script = GalleryUnlockScripts.collect(emptyList())

        assertTrue(script.contains("var hosts = [];"))
        assertTrue(script.contains("if (hosts.length > 0)"))
    }

    @Test
    fun `collector is synchronous so evaluateJavascript can read it without awaiting`() {
        val script = GalleryUnlockScripts.collect(coserHosts)

        assertFalse(script.contains("new Promise"))
        assertTrue(script.contains("JSON.stringify({items:"))
    }

    @Test
    fun `expand clicks data button or a continue-labelled control`() {
        val script = GalleryUnlockScripts.clickExpand()

        assertTrue(script.contains("querySelector('[data-reading-button]')"))
        assertTrue(script.contains("继续阅读"))
        assertTrue(script.contains("querySelectorAll('button, a')"))
        assertFalse(script.contains("new Promise"))
    }

    @Test
    fun `discover pages reports challenge title and last page link`() {
        val script = GalleryUnlockScripts.discoverPages()

        assertTrue(script.contains("challenge"))
        assertTrue(script.contains("a[aria-label='Last page']"))
        assertTrue(script.contains("just a moment"))
    }

    @Test
    fun `media hosts are lowercased and de-duplicated before injection`() {
        val script = GalleryUnlockScripts.collect(listOf("IMG.Coserslove.com", " img.coserslove.com ", ""))

        assertTrue(script.contains("var hosts = [\"img.coserslove.com\"];"))
        assertFalse(script.contains("IMG.Coserslove.com"))
    }
}
