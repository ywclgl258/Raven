package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.MirrorLeaseRouter
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyAppApiStrategyTest {
    @Test
    fun `210 preserves the challenge error and cools down the preferred host`() = runTest {
        val hosts = CopyHotApiSupport.COPY_API_HOSTS
        val firstUrl = "https://${hosts.first()}/api/v3/comics"
        val http = FakeHttpClientAdapter().apply {
            onUrlText(firstUrl, """{"code":210,"message":"限制"}""")
        }
        var now = 0L
        val strategy = CopyAppApiStrategy(
            httpClient = http,
            sessionStore = null,
            json = Json,
            clockMs = { now },
            displayName = "拷贝漫画",
            transport = CopyApiTransport(http, null, Json, "拷贝漫画"),
        )

        val failure = runCatching { strategy.request("comics", emptyList(), allowDynamicRefresh = false) }
            .exceptionOrNull()
        assertTrue(failure is SiteException.Forbidden && failure.isChallenge)
        assertEquals(firstUrl, http.recordedRequests.first().url)
        assertEquals(
            MirrorLeaseRouter.DEFAULT_FAILURE_COOLDOWN_MS,
            strategy.hostRouter.diagnostics().coolingDownHosts[hosts.first()],
        )

        val nextHost = hosts[4]
        val nextUrl = "https://$nextHost/api/v3/comics"
        http.onUrlText(nextUrl, """{"code":200,"results":{}}""")
        http.recordedRequests.clear()
        strategy.request("comics", emptyList(), allowDynamicRefresh = false)
        assertEquals(listOf(nextUrl), http.recordedRequests.map { it.url })

        now = MirrorLeaseRouter.DEFAULT_FAILURE_COOLDOWN_MS
        assertTrue(hosts.first() !in strategy.hostRouter.diagnostics().coolingDownHosts)
    }
}
