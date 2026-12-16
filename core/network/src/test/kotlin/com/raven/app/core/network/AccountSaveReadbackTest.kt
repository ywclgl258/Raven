package com.raven.app.core.network

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountMutation
import com.raven.app.core.sitespi.AccountOutcome
import com.raven.app.core.sitespi.AccountSnapshot
import com.raven.app.core.sitespi.AccountWriter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.accountFlag
import com.raven.app.core.sitespi.suspendRunCatching
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Local reference model plus the production confirmation path, both targeting a loopback fixture. */
class AccountSaveReadbackTest {
    private val site = SiteId.HANIME1
    private val host = "shelf.invalid"
    private val sessions = InMemorySiteSessionStore().apply { saveUsername(site, "first") }
    private val server = MockWebServer()
    private val saved = AtomicBoolean()
    private var onWait: () -> Unit = {}
    private val client = localClient()

    private fun localClient(): SiteHttpClient {
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(site, "Fixture", primaryKind = MediaKind.VIDEO, defaultHost = host)
        }
        val registry = SiteRegistry(listOf(plugin))
        val proxy = SystemProxySelector { null }
        val connections = ConnectionPool()
        val pool = RavenOkHttpPool(
            cacheDir = null, connectionPool = connections, dispatcher = Dispatcher(),
            dns = Dns { name ->
                check(name == host)
                listOf(InetAddress.getLoopbackAddress())
            },
            proxySelector = proxy,
            cookieJar = SiteCookieJar(sessions, registry),
            mediaRedirectCache = MediaRedirectCache(eligible = { false }),
            peerTracker = PeerTracker(),
            siteRegistryProvider = { registry },
            sessionStoreProvider = { sessions },
        )
        return SiteHttpClient(
            pool, HostPacer(clockMs = { 0L }, delayFn = { onWait() }), sessions,
            NetworkMonitor(null, proxy, connections), RateLimitLog(), registry, CustomAppDispatchers(Dispatchers.IO),
        )
    }

    private fun scenario(
        accept: Boolean = true,
        afterWrite: () -> MockResponse = { MockResponse().setResponseCode(204) },
        run: suspend () -> Unit,
    ) = server.use {
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/fixture/item") return MockResponse().setResponseCode(404)
                if (request.method == "GET") return MockResponse().setBody(saved.get().toString())
                if (request.method != "POST") return MockResponse().setResponseCode(405)
                if (!accept) return MockResponse().setResponseCode(403)
                saved.set(request.body.clone().readUtf8().removePrefix("saved=").toBooleanStrict())
                return afterWrite()
            }
        }
        server.start()
        runBlocking { run() }
    }

    private fun fixtureUrl() = server.url("/fixture/item").newBuilder().host(host).build().toString()

    private fun request(epoch: Long, target: Boolean? = null) = SiteHttpRequest(
        url = fixtureUrl(),
        siteId = site, kind = SiteRequestKind.API, authEpoch = epoch,
        method = if (target == null) SiteHttpMethod.GET else SiteHttpMethod.POST,
        body = target?.toString()?.encodeToByteArray(),
        allowCookies = false, allowCache = false, allowRetry = false, followRedirects = false,
        timeoutMs = if (target == null) 5_000L else 1_000L,
    )

    private val item = MediaItem(site, "7", "https://$host/fixture/item", MediaKind.VIDEO, "fixture")

    private fun writer(): AccountWriter {
        sessions.saveBearerToken(site, "fixture")
        val loopback = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest) =
                client.execute(request.copy(url = fixtureUrl()))
                    .copy(finalUrl = request.url)
        }
        return AccountWriter(site, sessions, loopback, "https://$host", supports = { true }) {
            val present = get("/fixture/item").bodyText().toBooleanStrict()
            val action = AccountMutation("/fixture/item", form = mapOf("saved" to (!present).toString()))
            AccountSnapshot(it.id, listOf(accountFlag("saved", present, "收藏", "取消收藏", action)))
        }
    }

    @Test
    fun productionReviewUsesFreshReadOnePostAndUncachedReadback() = scenario {
        val writer = writer()
        for (target in listOf(true, false)) {
            val review = writer.open(item) { true }
            assertEquals(AccountOutcome.VERIFIED, review.confirm(0))
            assertEquals(target, saved.get())
            assertEquals(AccountOutcome.CHANGED, review.confirm(0))
        }
        assertTraffic("GET", "GET", "POST saved=true", "GET", "GET", "GET", "POST saved=false", "GET")
    }

    @Test
    fun productionReviewRechecksPrivacyAfterHostPacing() = scenario {
        var allowed = true
        val review = writer().open(item) { allowed }
        var waits = 0
        onWait = { if (++waits == 2) allowed = false }
        assertTrue(suspendRunCatching { review.confirm(0) }.exceptionOrNull() is SiteException.Cancelled)
        assertTraffic("GET", "GET")
    }

    private suspend fun read(epoch: Long = sessions.authEpoch(site)): Boolean {
        val response = client.execute(request(epoch))
        check(response.code == 200 && !response.fromCache)
        return response.bodyText().toBooleanStrict()
    }

    private enum class Outcome { CANCELLED, STALE, UNCHANGED, DENIED, VERIFIED, CHECK_REQUIRED }

    private inner class Confirmation(val target: Boolean, val before: Boolean, val epoch: Long) {
        private val owner = sessions.getUsername(site)
        private val consumed = AtomicBoolean()

        suspend fun respond(approved: Boolean): Outcome {
            if (!consumed.compareAndSet(false, true) || !approved) return Outcome.CANCELLED
            if (owner == null || sessions.getUsername(site) != owner || sessions.authEpoch(site) != epoch) return Outcome.STALE
            val current = read(epoch)
            if (current == target) return Outcome.UNCHANGED
            if (current != before) return Outcome.STALE
            return try {
                val response = client.execute(request(epoch, target))
                when {
                    response.code == 403 -> Outcome.DENIED
                    response.code == 204 && read(epoch) == target -> Outcome.VERIFIED
                    else -> Outcome.CHECK_REQUIRED
                }
            } catch (_: SiteException.Network) {
                Outcome.CHECK_REQUIRED
            }
        }
    }

    private suspend fun prepare(target: Boolean): Confirmation {
        val epoch = sessions.authEpoch(site)
        return Confirmation(target, read(epoch), epoch)
    }

    private fun assertTraffic(vararg expected: String) {
        assertEquals(expected.size, server.requestCount)
        val actual = List(expected.size) {
            val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertNull(request.getHeader("Cookie"))
            assertNull(request.getHeader("Authorization"))
            if (request.method == "GET") "GET" else "${request.method} ${request.body.readUtf8()}"
        }
        assertEquals(expected.toList(), actual)
    }

    @Test
    fun trafficCounterCatchesTwoSeparatelyBuiltPostsEvenWithASingleExchangeGuard() = scenario {
        val epoch = sessions.authEpoch(site)
        repeat(2) { client.execute(request(epoch, true)) }
        assertThrows(AssertionError::class.java) { assertTraffic("POST true") }
        assertTraffic("POST true", "POST true")
    }

    @Test
    fun addAndRemoveEachRequireFreshConsentAndAnIndependentReadback() = scenario {
        val add = prepare(true)
        assertEquals(false, add.before)
        assertEquals(Outcome.VERIFIED, add.respond(true))
        assertEquals(Outcome.CANCELLED, add.respond(true))
        val remove = prepare(false)
        assertEquals(true, remove.before)
        assertEquals(Outcome.VERIFIED, remove.respond(true))
        assertEquals(false, read())
        assertTraffic("GET", "GET", "POST true", "GET", "GET", "GET", "POST false", "GET", "GET")
    }

    @Test
    fun repeatedTargetsCancellationAndAnotherClientReachingTheGoalSendNoWrite() = scenario {
        assertEquals(Outcome.UNCHANGED, prepare(false).respond(true))
        val cancelled = prepare(true)
        assertEquals(Outcome.CANCELLED, cancelled.respond(false))
        assertEquals(Outcome.CANCELLED, cancelled.respond(true))
        val changed = prepare(true)
        saved.set(true)
        assertEquals(Outcome.UNCHANGED, changed.respond(true))
        assertEquals(Outcome.UNCHANGED, prepare(true).respond(true))
        assertTraffic("GET", "GET", "GET", "GET", "GET", "GET", "GET")
    }

    @Test
    fun replacedIdentityAndReopenedSessionInvalidateTheConfirmation() = scenario {
        val old = prepare(true)
        sessions.saveUsername(site, "second")
        assertEquals(Outcome.STALE, old.respond(true))
        val reopened = prepare(true)
        sessions.clearSite(site)
        sessions.saveUsername(site, "second")
        assertEquals(Outcome.STALE, reopened.respond(true))
        assertTraffic("GET", "GET")
    }

    @Test
    fun switchingWhileQueuedForPostIsRejectedByTheNativeClientBeforeSending() = scenario {
        val pending = prepare(true)
        var waits = 0
        onWait = {
            if (++waits == 2) sessions.clearSite(site)
        }
        assertTrue(suspendRunCatching { pending.respond(true) }.exceptionOrNull() is SiteException.Cancelled)
        assertTraffic("GET", "GET")
    }

    @Test
    fun rejectionPreservesTheExistingStateAndConsumesConsent() = scenario(accept = false) {
        val pending = prepare(true)
        assertEquals(Outcome.DENIED, pending.respond(true))
        assertEquals(Outcome.CANCELLED, pending.respond(true))
        assertEquals(false, read())
        assertTraffic("GET", "GET", "POST true", "GET")
    }

    @Test
    fun switchingAfterReceiptSuppressesTheOldAccountResponse() = scenario(afterWrite = {
        sessions.clearSite(site)
        MockResponse().setResponseCode(204)
    }) {
        val pending = prepare(true)
        assertTrue(suspendRunCatching { pending.respond(true) }.exceptionOrNull() is SiteException.Cancelled)
        assertTraffic("GET", "GET", "POST true")
    }

    @Test
    fun timedOutAfterCommitNeedsOnlyAReadAndCannotReplayTheConfirmation() =
        scenario(afterWrite = { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }) {
            val pending = prepare(true)
            assertEquals(Outcome.CHECK_REQUIRED, pending.respond(true))
            assertEquals(Outcome.CANCELLED, pending.respond(true))
            assertEquals(true, read())
            assertTraffic("GET", "GET", "POST true", "GET")
        }
}
