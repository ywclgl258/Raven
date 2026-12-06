package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpResponse
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicCommonChallengeTest {
    @Test
    fun `403 and 503 challenge pages throw Forbidden with isChallenge true`() {
        val cases = listOf(
            SiteHttpResponse(403, "https://comic.example/", body = "Checking your browser before accessing".toByteArray()),
            SiteHttpResponse(403, "https://comic.example/", body = "DDoS-Guard protection".toByteArray()),
            SiteHttpResponse(
                503,
                "https://comic.example/",
                headers = mapOf("cf-mitigated" to listOf("challenge")),
                body = "Just a moment...".toByteArray(),
            ),
        )
        for (response in cases) {
            val error = runCatching { response.throwIfNotSuccessful(SiteId.NHENTAI, "Comic") }.exceptionOrNull()
            assertTrue("Expected challenge Forbidden for ${response.code}, got $error", error is SiteException.Forbidden && error.isChallenge)
        }

        val plain403 = runCatching {
            SiteHttpResponse(403, "https://comic.example/", body = "Forbidden".toByteArray())
                .throwIfNotSuccessful(SiteId.NHENTAI, "Comic")
        }.exceptionOrNull()
        assertTrue(plain403 is SiteException.Forbidden && !plain403.isChallenge)

        val plain503 = runCatching {
            SiteHttpResponse(503, "https://comic.example/", body = "Service Unavailable".toByteArray())
                .throwIfNotSuccessful(SiteId.NHENTAI, "Comic")
        }.exceptionOrNull()
        assertTrue(plain503 is SiteException.Network)
        assertFalse(plain503 is SiteException.Forbidden)
    }
}
