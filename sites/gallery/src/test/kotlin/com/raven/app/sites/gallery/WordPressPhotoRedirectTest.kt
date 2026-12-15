package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SiteHttpResponse
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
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
        val firstBody = firstPage()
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

    @Test
    fun timedOutContinuationRetriesJustThatPageOnceAndKeepsImageOrder() = runTest {
        val second = "${POST}2/"
        val http = FakeHttpClientAdapter().apply {
            stubHtml(POST, firstPage())
            stubDynamic(second) {
                if (recordedRequests.count { request -> request.url == second } == 1) {
                    throw SiteException.Network("timeout", cause = InterruptedIOException("timeout"))
                }
                SiteHttpResponse(200, second, body = article("second").toByteArray())
            }
        }
        val gallery = EveriaSitePlugin(http).gallerySource.loadGalleryDetail(POST)
        assertEquals(listOf("first.webp", "second.webp"), gallery.pages.map { it.imageUrl.substringAfterLast('/') })
        assertEquals(listOf(POST, second, second), http.recordedRequests.map { it.url })
    }

    @Test
    fun aPersistentTimeoutStopsAfterOneRetryAndOtherFailuresNeverRetry() = runTest {
        val cases = listOf(
            SiteException.Network("timeout", cause = SocketTimeoutException()) to 2,
            SiteException.Network("HTTP 503") to 1,
            SiteException.Forbidden(isChallenge = true) to 1,
            CancellationException("cancel") to 1,
        )
        for ((failure, attempts) in cases) {
            val http = FakeHttpClientAdapter().apply {
                stubHtml(POST, firstPage())
                stubDynamic("${POST}2/") { throw failure }
            }
            val source = EveriaSitePlugin(http).gallerySource
            val error = runCatching { source.loadGalleryDetail(POST) }.exceptionOrNull()
            assertEquals(failure.javaClass, error?.javaClass)
            assertEquals(attempts, http.recordedRequests.count { it.url == "${POST}2/" })
        }
    }

    private fun firstPage() = article(
        "first", """<div class="page-links"><a class="post-page-numbers" href="${POST}2/">2</a></div>""",
    )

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
