package com.raven.app.sites.gallery

import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.sites.gallery.CosersloveTestFixtures.BASE
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CosersloveDirectoryTest {

    @Test
    fun directoryParsesCosersCategoriesTagsAndFiltersByQuery() = runTest {
        val coserId = "5e86d3b2-0903-4d0b-932e-8d39780ea8cc"
        val cosersHtml = """
            <html><body>
              <header><a href="/coser/99999999-9999-4999-8999-999999999999">Nav Ignored</a></header>
              <main>
                <a href="/coser/$coserId">
                  <img src="https://img.coserslove.com/avatar/$coserId.avif" />
                  <h3>@Luna</h3>
                  <span>42</span>
                </a>
              </main>
            </body></html>
        """.trimIndent()
        val categoriesHtml = """
            <html><body><main>
              <a href="/category/genshin"><h3>原神</h3><span>128</span></a>
              <a href="/category/star-rail"><h3>星穹铁道</h3><span>95</span></a>
            </main></body></html>
        """.trimIndent()
        val tagsHtml = """
            <html><body><main>
              <a href="/tag/maid">#女仆 <span>64</span></a>
              <a href="/tag/jk">#JK <span>112</span></a>
            </main></body></html>
        """.trimIndent()

        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/cosers", cosersHtml)
            stubHtml("$BASE/categories", categoriesHtml)
            stubHtml("$BASE/tags", tagsHtml)
        }
        val plugin = CosersloveSitePlugin(http)
        assertEquals(listOf("cosers", "categories", "tags"), plugin.directorySource.directorySections().map { it.id })

        val cosers = plugin.directorySource.loadDirectory("cosers")
        assertEquals(1, cosers.size)
        assertEquals(coserId, cosers[0].id)
        assertEquals("Luna", cosers[0].title)
        assertEquals(42, cosers[0].itemCount)
        assertEquals(SearchScope.AUTHOR, cosers[0].kind)
        assertEquals("https://img.coserslove.com/avatar/$coserId.avif", cosers[0].coverUrl)

        val categories = plugin.directorySource.loadDirectory("categories", query = "星穹")
        assertEquals(1, categories.size)
        assertEquals("star-rail", categories[0].id)
        assertEquals(95, categories[0].itemCount)

        val tags = plugin.directorySource.loadDirectory("tags")
        assertEquals(listOf("maid", "jk"), tags.map { it.id })
        assertEquals(listOf("女仆", "JK"), tags.map { it.title })
        assertEquals(SearchScope.TAG, tags[0].kind)

        assertTrue(
            runCatching { plugin.directorySource.loadDirectory("unknown") }.exceptionOrNull() is SiteException.Unsupported,
        )
    }
}
