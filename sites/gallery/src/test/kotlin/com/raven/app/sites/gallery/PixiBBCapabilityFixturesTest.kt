package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5 base-capability fixtures for PixiBB: shared gallery HTTP error mapping, challenge
 * handling and video/directory validation/cache flags.
 */
class PixiBBCapabilityFixturesTest {
    private val hub = "https://hub.pixibb.com"
    private val photo = "https://cosplay.pixibb.com/forest/"
    private val video = "${photo}videos/"
    private suspend fun PixiBBSitePlugin.home() = requireNotNull(feedSource).loadHome()

    private fun plugin(response: (com.raven.app.core.sitespi.SiteHttpRequest) -> SiteHttpResponse) =
        PixiBBSitePlugin(FakeHttpClientAdapter().apply { stubDynamic("$hub/home/") { response(it) } })

    @Test
    fun `pixibb maps 404 401 403 429 500 and challenge to typed errors`() = runTest {
        assertTrue(
            runCatching { plugin { req -> SiteHttpResponse(404, req.url) }.home() }
                .exceptionOrNull() is SiteException.NotFound,
        )
        assertTrue(
            runCatching { plugin { req -> SiteHttpResponse(401, req.url) }.home() }
                .exceptionOrNull() is SiteException.AuthRequired,
        )
        val forbiddenPlugin = plugin { req -> SiteHttpResponse(403, req.url) }
        val forbidden = runCatching { forbiddenPlugin.home() }.exceptionOrNull()
        assertTrue(forbidden is SiteException.Forbidden)
        assertFalse((forbidden as SiteException.Forbidden).isChallenge)

        val challenged = plugin { req ->
            SiteHttpResponse(
                code = 403,
                finalUrl = req.url,
                headers = mapOf("cf-mitigated" to listOf("challenge")),
                body = "Just a moment...".toByteArray(),
            )
        }
        val challengeError = runCatching { challenged.home() }.exceptionOrNull()
        assertTrue(challengeError is SiteException.Forbidden)
        assertTrue((challengeError as SiteException.Forbidden).isChallenge)

        val limited = plugin { req ->
            SiteHttpResponse(
                code = 429,
                finalUrl = req.url,
                headers = mapOf("Retry-After" to listOf("11")),
            )
        }
        val rateError = runCatching { limited.home() }.exceptionOrNull()
        assertTrue("expected RateLimited, got $rateError", rateError is SiteException.RateLimited)
        assertEquals(11L, (rateError as SiteException.RateLimited).retryAfterSeconds)

        assertTrue(
            runCatching { plugin { req -> SiteHttpResponse(500, req.url) }.home() }
                .exceptionOrNull() is SiteException.Network,
        )

        val missingDetail = PixiBBSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(photo, "", code = 404)
        })
        assertTrue(
            runCatching { requireNotNull(missingDetail.gallerySource).loadGalleryDetail(photo) }
                .exceptionOrNull() is SiteException.NotFound,
        )
    }

    @Test
    fun `pixibb video and directory reject invalid targets and video fetches bypass cache`() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml(
                video,
                """<h1 class="pixibb-videos-heading">Forest</h1>
                   <div class="pixibb-video-card" data-embed="https://myvidplay.com/e/one"></div>""",
            )
            stubHtml(photo, "", code = 404)
        }
        val plugin = PixiBBSitePlugin(http)
        val videos = requireNotNull(plugin.videoSource)
        val detail = videos.loadVideoDetail(video)
        assertEquals(listOf("https://myvidplay.com/e/one"), detail.externalPlayers.map { it.url })
        assertFalse(http.recordedRequests.last().allowCache)
        assertTrue(
            runCatching { videos.loadVideoDetail(photo) }.exceptionOrNull() is SiteException.Unsupported,
        )
        assertTrue(
            runCatching { videos.loadVideoDetail("https://example.invalid/forest/videos/") }
                .exceptionOrNull() is SiteException.Unsupported,
        )

        val missingVideo = PixiBBSitePlugin(FakeHttpClientAdapter().apply {
            stubHtml(video, "", code = 404)
        })
        assertTrue(
            runCatching { requireNotNull(missingVideo.videoSource).loadVideoDetail(video) }
                .exceptionOrNull() is SiteException.NotFound,
        )

        val directory = requireNotNull(plugin.directorySource)
        assertTrue(
            runCatching { directory.loadDirectory("unknown", page = 1) }
                .exceptionOrNull() is SiteException.Unsupported,
        )
        assertTrue(
            runCatching { directory.loadDirectory("models", page = 0) }
                .exceptionOrNull() is SiteException.Unsupported,
        )
        assertTrue(
            runCatching { directory.loadDirectory("models", page = 1) }
                .exceptionOrNull() is SiteException.NotFound,
        )
        assertTrue(directory.loadDirectory("models", page = 2).isEmpty())
    }
}
