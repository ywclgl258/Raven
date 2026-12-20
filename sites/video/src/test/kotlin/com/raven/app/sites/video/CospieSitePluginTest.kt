package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CospieSitePluginTest {
    @Test
    fun browsingDoesNotSubmitTheAgeConfirmation() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(HOME, body = GATE)
        val plugin = CospieSitePlugin(http, InMemorySiteSessionStore())
        assertEquals(AuthMode.AgeConfirmation, plugin.authProvider.mode)
        val failure = suspendRunCatching { plugin.feedSource.loadHome() }.exceptionOrNull()
        assertTrue(failure is SiteException.AuthRequired)
        assertTrue(failure?.message.orEmpty().contains("未授权自动恢复"))
        assertFalse(plugin.descriptor.hasAccountWatchLater)
        val enableFailure = suspendRunCatching { plugin.authProvider.setAutomaticAgeConfirmation(true) }.exceptionOrNull()
        assertTrue(enableFailure is SiteException.AuthRequired)
        assertEquals(listOf(HOME), http.requests.map { it.url })
    }

    @Test
    fun searchGateKeepsTheQueryAndRequiresUserConsent() = runTest {
        val http = FakeHttpClientAdapter()
        val url = HOME + "?q=forest"
        http.onGet(url, body = GATE.replace("next=/", "next=/?q=forest"))
        val plugin = CospieSitePlugin(http, InMemorySiteSessionStore())
        val result = suspendRunCatching { plugin.search(FeedRequest(plugin.id, query = "forest")) }
        assertTrue(result.exceptionOrNull() is SiteException.AuthRequired)
        assertEquals(listOf(url), http.requests.map { it.url })
    }

    @Test
    fun explicitConsentUsesTheOfficialRouteAndChecksTheResultingCatalog() = runTest {
        val http = FakeHttpClientAdapter()
        val sessions = InMemorySiteSessionStore()
        http.onGetDynamic(CONFIRM) { _ ->
            sessions.saveCookies(SiteId.COSPIE, mapOf("test_session" to "sample"))
            SiteHttpResponse(code = 200, finalUrl = HOME, body = CATALOG.toByteArray())
        }
        http.onGet(HOME, body = CATALOG)
        val plugin = CospieSitePlugin(http, sessions)
        assertTrue(plugin.authProvider.confirmAge().isAuthenticated)
        val consent = http.requests.single()
        assertEquals(CONFIRM, consent.url)
        assertTrue(consent.allowCookies)
        assertFalse(consent.allowRetry)
        assertFalse(consent.allowCache)
        assertEquals("123", plugin.feedSource.loadHome().primaryFeedPage?.items?.single()?.id)
        plugin.authProvider.logout()
        assertTrue(sessions.getCookies(SiteId.COSPIE).isEmpty())
    }

    @Test
    fun unchangedAgeGateDoesNotReportConsentAsSuccessful() = runTest {
        val http = FakeHttpClientAdapter()
        http.onGet(CONFIRM, body = GATE, finalUrl = HOME)
        val failure = suspendRunCatching { CospieSitePlugin(http, InMemorySiteSessionStore()).authProvider.confirmAge() }
            .exceptionOrNull()
        assertTrue(failure is SiteException.AuthRequired)
        assertEquals(listOf(CONFIRM), http.requests.map { it.url })
    }

    @Test
    fun validOptInRestoresTheSessionAndRevocationStopsAutomaticConfirmation() = runTest {
        val http = FakeHttpClientAdapter()
        val sessions = InMemorySiteSessionStore().apply { saveCookies(SiteId.COSPIE, mapOf("test_session" to "sample")) }
        http.onGetDynamic(HOME) { _ ->
            val html = if (sessions.getCookies(SiteId.COSPIE).isNotEmpty()) CATALOG else GATE
            SiteHttpResponse(code = 200, finalUrl = HOME, body = html.toByteArray())
        }
        http.onGetDynamic(CONFIRM) { _ ->
            sessions.saveCookies(SiteId.COSPIE, mapOf("test_session" to "renewed"))
            SiteHttpResponse(code = 200, finalUrl = HOME, body = CATALOG.toByteArray())
        }
        val plugin = CospieSitePlugin(http, sessions)
        assertFalse(plugin.authProvider.currentAuthState().automaticAgeConfirmation)
        plugin.authProvider.setAutomaticAgeConfirmation(true)
        assertTrue(plugin.authProvider.currentAuthState().automaticAgeConfirmation)

        sessions.removeCookies(SiteId.COSPIE, setOf("test_session"))
        assertEquals("123", plugin.feedSource.loadHome().primaryFeedPage?.items?.single()?.id)
        assertEquals(1, http.requests.count { it.url == CONFIRM })

        plugin.authProvider.setAutomaticAgeConfirmation(false)
        assertFalse(plugin.authProvider.currentAuthState().automaticAgeConfirmation)
        sessions.removeCookies(SiteId.COSPIE, setOf("test_session"))
        val failure = suspendRunCatching { plugin.feedSource.loadHome() }.exceptionOrNull()
        assertTrue(failure is SiteException.AuthRequired)
        assertEquals(1, http.requests.count { it.url == CONFIRM })
    }

    @Test
    fun expiredApprovalAndChangedAgeTermsRequireUserConfirmation() = runTest {
        val fixtures = listOf(
            "1" to GATE,
            (System.currentTimeMillis() + 60_000L).toString() to GATE.replace("18", "21"),
        )
        fixtures.forEach { (expiry, gate) ->
            val sessions = InMemorySiteSessionStore().apply {
                saveSecret(SiteId.COSPIE, "automatic_age_confirmation_expires_at", expiry)
            }
            val http = FakeHttpClientAdapter().apply { onGet(HOME, body = gate) }
            val plugin = CospieSitePlugin(http, sessions)
            val failure = suspendRunCatching { plugin.feedSource.loadHome() }.exceptionOrNull()
            assertTrue(failure is SiteException.AuthRequired)
            assertEquals(listOf(HOME), http.requests.map { it.url })
        }
    }

    private companion object {
        const val HOME = "https://cospie.xyz/"
        const val CONFIRM = "${HOME}age?next=/"
        val GATE = """
            <h1>成人内容提示</h1>
            <p>进入前请确认：您已年满 18 周岁，且所在地区允许浏览此类内容。</p>
            <a href="/age?next=/">我已满 18 岁，进入</a>
        """.trimIndent()
        const val CATALOG = """<div class="grid"><a class="card" href="/watch/123"><img src="/cover.jpg"><h3>Sample Clip</h3></a></div>"""
    }
}
