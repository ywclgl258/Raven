package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteHttpResponseSupportTest {
    private val site = SiteId.NHENTAI

    @Test
    fun challengeDetectionRespectsStrictConditionalAndContentMarkers() {
        assertTrue(isChallengeHtml("<html><title>Just a moment...</title></html>"))
        assertTrue(isChallengeHtml("Checking your browser before accessing"))
        assertTrue(isChallengeHtml("plain body", cfMitigatedHeader = "challenge"))
        assertFalse(isChallengeHtml("   "))

        val withContent = "<html><main>DDoS-Guard mentioned here</main></html>"
        assertFalse(isChallengeHtml(withContent, validContentMarkers = listOf("<main")))
        assertTrue(isChallengeHtml("<html>DDoS-Guard protection</html>", validContentMarkers = listOf("<main")))
        assertTrue(isChallengeHtml("<html>custom-interstitial</html>", extraMarkers = listOf("custom-interstitial")))

        val headerResponse = SiteHttpResponse(
            code = 403,
            finalUrl = "https://example.test/",
            headers = mapOf("cf-mitigated" to listOf("challenge")),
        )
        assertTrue(headerResponse.isChallengeResponse())
    }

    @Test
    fun rateLimitDetectionUsesExactSharedMarkersAndSupportsExtraAndContentGuards() {
        assertTrue(isRateLimitHtml("Error 1015: You are being rate limited"))
        assertTrue(isRateLimitHtml("Request limit exceeded"))
        assertFalse(isRateLimitHtml("Your request limit settings were saved"))
        assertTrue(isRateLimitHtml("触发限流", extraMarkers = listOf("触发限流")))
        assertFalse(isRateLimitHtml("<article>Too many requests</article>", validContentMarkers = listOf("<article")))
        assertFalse(isRateLimitHtml(""))
    }

    @Test
    fun throwIfNotSuccessfulMapsStandardStatusesAndCallbacks() {
        SiteHttpResponse(200, "https://example.test/").throwIfNotSuccessful(site, "TestSite")

        val e401 = runCatching {
            SiteHttpResponse(401, "https://example.test/").throwIfNotSuccessful(site, "TestSite")
        }.exceptionOrNull()
        assertTrue(e401 is SiteException.AuthRequired)

        val e403Challenge = runCatching {
            SiteHttpResponse(403, "https://example.test/", body = "Checking your browser".toByteArray())
                .throwIfNotSuccessful(site, "TestSite")
        }.exceptionOrNull()
        assertTrue(e403Challenge is SiteException.Forbidden && e403Challenge.isChallenge)

        val e403Plain = runCatching {
            SiteHttpResponse(403, "https://example.test/", body = "Forbidden".toByteArray())
                .throwIfNotSuccessful(site, "TestSite")
        }.exceptionOrNull()
        assertTrue(e403Plain is SiteException.Forbidden && !e403Plain.isChallenge)

        val e403Rate = runCatching {
            SiteHttpResponse(403, "https://example.test/", body = "Error 1015".toByteArray())
                .throwIfNotSuccessful(site, "TestSite", rateLimitDetector = { _, body -> isRateLimitHtml(body) })
        }.exceptionOrNull()
        assertTrue(e403Rate is SiteException.RateLimited)

        val e403Region = runCatching {
            SiteHttpResponse(403, "https://example.test/", body = "country restricted".toByteArray())
                .throwIfNotSuccessful(
                    site,
                    "TestSite",
                    regionRestrictedDetector = { _, body -> body.contains("country restricted") },
                )
        }.exceptionOrNull()
        assertTrue(e403Region is SiteException.RegionRestricted)

        val e404 = runCatching {
            SiteHttpResponse(404, "https://example.test/").throwIfNotSuccessful(site, "TestSite")
        }.exceptionOrNull()
        assertTrue(e404 is SiteException.NotFound)

        val e429 = runCatching {
            SiteHttpResponse(
                429,
                "https://example.test/",
                headers = mapOf("Retry-After" to listOf("12")),
            ).throwIfNotSuccessful(site, "TestSite")
        }.exceptionOrNull()
        assertTrue(e429 is SiteException.RateLimited && e429.retryAfterSeconds == 12L)

        val e503Challenge = runCatching {
            SiteHttpResponse(503, "https://example.test/", body = "DDoS-Guard".toByteArray())
                .throwIfNotSuccessful(site, "TestSite")
        }.exceptionOrNull()
        assertTrue(e503Challenge is SiteException.Forbidden && e503Challenge.isChallenge)

        val e503Plain = runCatching {
            SiteHttpResponse(503, "https://example.test/", body = "Maintenance".toByteArray())
                .throwIfNotSuccessful(site, "TestSite")
        }.exceptionOrNull()
        assertTrue(e503Plain is SiteException.Network)

        val e500 = runCatching {
            SiteHttpResponse(500, "https://example.test/").throwIfNotSuccessful(site, "TestSite")
        }.exceptionOrNull()
        assertTrue(e500 is SiteException.Network)

        val e509 = runCatching {
            SiteHttpResponse(509, "https://example.test/").throwIfNotSuccessful(
                site,
                "TestSite",
                customError = { code, _, _ ->
                    if (code == 509) SiteException.QuotaExceeded("quota", site) else null
                },
            )
        }.exceptionOrNull()
        assertTrue(e509 is SiteException.QuotaExceeded)
        assertEquals("quota", e509?.message)
    }
}
