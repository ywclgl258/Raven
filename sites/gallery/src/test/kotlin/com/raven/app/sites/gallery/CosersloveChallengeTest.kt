package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.sites.gallery.CosersloveTestFixtures.BASE
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CosersloveChallengeTest {

    @Test
    fun challengesAndPlainForbiddenResponsesStopAfterOneRequestEach() = runTest {
        val http = FakeHttpClientAdapter().apply {
            stubHtml("$BASE/", "Synthetic block page", code = 403, headers = mapOf("Cf-Mitigated" to listOf("challenge")))
            stubHtml("$BASE/page/2", "<title>Just a moment</title><p>Checking your browser</p>")
            stubHtml("$BASE/page/3", "Access denied", code = 403)
            stubHtml("$BASE/page/4", "Synthetic challenge", code = 503, headers = mapOf("Cf-Mitigated" to listOf("challenge")))
        }
        val plugin = CosersloveSitePlugin(http)
        val expectedChallenges = listOf(true, true, false, true)
        expectedChallenges.forEachIndexed { index, challenged ->
            val request = FeedRequest(plugin.id, page = index + 1)
            val failure = runCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull() as SiteException.Forbidden
            assertEquals(plugin.id, failure.siteId)
            assertEquals(challenged, failure.isChallenge)
        }
        assertEquals(4, http.recordedRequests.size)
    }
}
