package com.raven.app.feature.settings.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryUnlockScriptsTest {

    private val coserHosts = listOf("img.coserslove.com")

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
