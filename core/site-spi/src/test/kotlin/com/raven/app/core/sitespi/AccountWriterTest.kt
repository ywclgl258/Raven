package com.raven.app.core.sitespi

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountWriterTest {
    private val site = SiteId.IWARA
    private val store = InMemorySiteSessionStore().apply { saveBearerToken(site, "first", "reader") }
    private val item = MediaItem(site, "7", "https://example.org/7", MediaKind.VIDEO, "work")
    private var allowed = true
    private var subject = "reader:7"
    private var saved = false
    private var reads = 0
    private var submissions = 0
    private var beforeDispatch: suspend () -> Unit = {}
    private var onWrite: suspend () -> Unit = { saved = true }
    private val http = object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            if (request.method == SiteHttpMethod.GET) {
                reads++
            } else {
                beforeDispatch()
                requireNotNull(currentCoroutineContext()[AccountDispatchGuard]).check()
                submissions++
                onWrite()
            }
            return SiteHttpResponse(200, request.url, body = saved.toString().encodeToByteArray())
        }
    }
    private val writer = AccountWriter(site, store, http, "https://example.org", supports = { true }) {
        val active = get("/7").bodyText().toBooleanStrict()
        val change = AccountMutation("/7", form = mapOf("saved" to (!active).toString()))
        AccountSnapshot(subject, listOf(accountFlag("save", active, "收藏", "取消收藏", change)))
    }

    private suspend fun open() = writer.open(item) { allowed }

    @Test fun anotherClientReachedTheTargetOrTheAuthorChanged() = runTest {
        val first = open()
        saved = true
        assertEquals(AccountOutcome.ALREADY_SET, first.confirm(0))
        val second = open()
        subject = "someone-else:7"
        assertEquals(AccountOutcome.CHANGED, second.confirm(0))
        assertEquals(0, submissions)
    }

    @Test fun newSessionPrivacyAndQueuedRevocationAllBlockDispatch() = runTest {
        val old = open()
        store.saveBearerToken(site, "other", "new")
        assertTrue(runCatching { old.confirm(0) }.exceptionOrNull() is SiteException.Cancelled)
        val fresh = open()
        beforeDispatch = { allowed = false }
        assertTrue(runCatching { fresh.confirm(0) }.exceptionOrNull() is SiteException.Cancelled)
        assertTrue(runCatching { open() }.exceptionOrNull() is SiteException.Cancelled)
        allowed = true
        store.clearSite(site)
        assertTrue(runCatching { open() }.exceptionOrNull() is SiteException.AuthRequired)
        assertEquals(0, submissions)
    }

    @Test fun timeoutAfterDeliveryIsReadOnlyEvenWhenStateMatches() = runTest {
        onWrite = {
            saved = true
            throw IOException("lost response")
        }
        val review = open()
        assertEquals(AccountOutcome.UNVERIFIED, review.confirm(0))
        assertEquals(3, reads)
        assertEquals(AccountOutcome.CHANGED, review.confirm(0))
        assertEquals("已收藏", open().status)
        assertEquals(1, submissions)
    }

    @Test fun noSuccessOnContradictoryReadbackOrSwitchDuringSubmission() = runTest {
        onWrite = {}
        assertEquals(AccountOutcome.UNVERIFIED, open().confirm(0))
        onWrite = { store.saveBearerToken(site, "other") }
        assertTrue(runCatching { open().confirm(0) }.exceptionOrNull() is SiteException.Cancelled)
        assertEquals(5, reads)
        assertEquals(2, submissions)
    }

    @Test fun invalidResponsesAndUnexpectedDestinationsFailBeforeAnyWrite() = runTest {
        val risky = listOf("//example.net/path", "/7/%2e%2e/another", "/path#fragment")
        for (path in risky) {
            val unsafe = AccountWriter(site, store, http, "https://example.org", supports = { true }) {
                get(path)
                error("Invalid target accepted")
            }
            assertTrue(runCatching { unsafe.open(item) { true } }.exceptionOrNull() is SiteException.ParseError)
        }
        assertEquals(0, reads)
        val responses = listOf(
            SiteHttpResponse(200, "https://example.net/7"),
            SiteHttpResponse(200, item.url, fromCache = true),
            SiteHttpResponse(401, item.url, headers = mapOf("cf-mitigated" to listOf("challenge"))),
        )
        for (result in responses) {
            val client = object : HttpClientAdapter {
                override suspend fun execute(request: SiteHttpRequest) = result
            }
            val unsafe = AccountWriter(site, store, client, "https://example.org", supports = { true }) {
                get("/7")
                error("Invalid response accepted")
            }
            assertTrue(runCatching { unsafe.open(item) { true } }.exceptionOrNull() is SiteException.ParseError)
            assertTrue(store.hasSession(site))
        }
    }

    @Test fun overlappingScreensShareOnePermitAndCancelledCallsDoNotReplay() = runTest {
        val first = open()
        val second = open()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        onWrite = {
            entered.complete(Unit)
            release.await()
        }
        val pending = async { first.confirm(0) }
        entered.await()
        assertEquals(AccountOutcome.BUSY, second.confirm(0))
        pending.cancel()
        pending.join()
        assertEquals(AccountOutcome.CHANGED, first.confirm(0))
        assertEquals(AccountOutcome.CHANGED, second.confirm(0))
        assertEquals(1, submissions)
    }
}
