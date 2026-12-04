package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordPressPhotoRedirectTest {
    @Test
    fun redirectToAnotherPostCannotSupplyOrCacheImagesForRequestedPost() = runTest {
        val http = FakeHttpClientAdapter()
        val source = EveriaSitePlugin(http).gallerySource
        http.stubHtml(POST, article("wrong"), finalUrl = POST.replace("original", "other"))
        val failure = runCatching { source.loadGalleryDetail(POST) }.exceptionOrNull()
        assertTrue(failure is SiteException.ParseError)

        http.stubHtml(POST, article("correct"))
        val resolved = source.resolvePageImage("$POST#1-1-0", preferOriginal = false, forceReload = false)
        assertEquals("https://cdn.example.net/correct.webp", resolved.imageUrl)
        assertEquals(listOf(POST, POST), http.recordedRequests.map { it.url })
    }

    @Test
    fun secondPageRedirectToFirstIsRejectedAndCanBeRetriedThroughAMirror() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = EveriaSitePlugin(http)
        val source = plugin.gallerySource
        val second = "${POST}2/"
        val firstBody = article("first", """<div class="page-links"><a class="post-page-numbers" href="$second">2</a></div>""")
        http.stubHtml(POST, firstBody)
        http.stubHtml(second, firstBody, finalUrl = POST)

        val failure = runCatching { source.loadGalleryDetail(POST) }.exceptionOrNull()
        assertTrue(failure is SiteException.ParseError)
        assertNull(plugin.engine.decodePageIdentity("$POST#2-2-0"))

        http.stubHtml(second, article("second"), finalUrl = second.replace("everia.club", "www.everia.club").trimEnd('/'))
        val recovered = source.loadGalleryDetail(POST)
        assertEquals(listOf("first.webp", "second.webp"), recovered.pages.map { it.imageUrl.substringAfterLast('/') })
        val cached = source.resolvePageImage(recovered.pages.last().pageUrl, preferOriginal = false, forceReload = false)
        assertEquals(recovered.pages.last().imageUrl, cached.imageUrl)
        assertEquals(2, http.recordedRequests.count { it.url == second })
    }

    private fun article(image: String, pagination: String = "") =
        """
        <html><body><article class="post"><div class="entry-content">
        <figure><img src="https://cdn.example.net/$image.webp" /></figure>
        $pagination
        </div></article></body></html>
        """.trimIndent()

    private companion object {
        const val POST = "https://everia.club/2026/11/05/original/"
    }
}
