package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SiteAuthCancelledException
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSiteExchangeTest {
    private val sessions = InMemorySiteSessionStore()
    private val source = SiteHttpRequest(
        "https://example.test/page", SiteId.IWARA, kind = SiteRequestKind.API,
        headers = mapOf("X-Test" to "keep", "Range" to "bytes=1-", "Cache-Control" to "public"),
        rangeHeader = "bytes=10-", body = "sample".encodeToByteArray(), contentType = "text/plain",
        allowRetry = false, followRedirects = false, timeoutMs = 123, maxResponseBytes = 456,
    )

    @Test
    fun onlyAnonymousPublicReadsReceiveANativeTransportBudget() {
        val sample = SiteHttpRequest(source.url, SiteId.IWARA, allowCache = false, maxResponseBytes = 321)
        fun selected(request: SiteHttpRequest, signed: Boolean = false): Int? {
            var budget: Int? = null
            NativeSiteExchange(request, request.url, sessions, signed) { built, _, _, _ ->
                budget = built.tag(NativePublicRead::class.java)?.limit
            }.enqueue()
            return budget
        }
        assertEquals(if (RustParsers.available) 321 else null, selected(sample))
        assertEquals(null, selected(sample, signed = true))
        assertEquals(null, selected(sample.copy(authEpoch = 0)))
        assertEquals(null, selected(sample.copy(method = SiteHttpMethod.POST)))
        assertEquals(null, selected(sample.copy(kind = SiteRequestKind.MEDIA)))
        assertEquals(null, selected(sample.copy(rangeHeader = "bytes=0-1")))
        assertEquals(null, selected(sample.copy(sessionScope = RequestSessionScope.ISOLATED)))
        sessions.saveCookies(SiteId.IWARA, mapOf("s" to "fixture"))
        assertEquals(null, selected(sample))
    }

    @Test
    fun decoratedHeadersAreCheckedBeforeCrossingTheTransportBoundary() {
        val request = Request.Builder().url(source.url).build()
        assertTrue(request.isPublicRead())
        for (name in listOf("Cookie", "Proxy-Authorization", "X-Api-Key", "AUTHORIZATION", "Range")) {
            assertTrue(!request.newBuilder().header(name, "example").build().isPublicRead())
        }
        assertTrue(!request.newBuilder().url("http://example.test").build().isPublicRead())
        assertTrue(!request.newBuilder().url("https://user@example.test").build().isPublicRead())
    }

    @Test
    fun sameManagedCallReceivesTheRoutedRequestAndItsBudgetOnce() {
        sessions.saveCookies(SiteId.IWARA, mapOf("s" to "fixture"))
        for (method in SiteHttpMethod.entries) for (scope in RequestSessionScope.entries) {
            for (signed in listOf(true, false)) {
                val request = source.copy(method = method, sessionScope = scope)
                val expected = request.kotlinPlan(scope == RequestSessionScope.SITE, false)
                var calls = 0
                NativeSiteExchange(request, request.url, sessions, signed) { built, route, timeout, max ->
                    calls++
                    assertEquals(if (signed) "signed" else expected.client, route)
                    assertEquals(123L, timeout)
                    assertEquals(456L, max)
                    assertSame(request, built.tag(SiteRequestTag::class.java)?.siteRequest)
                    assertEquals(method.name, built.method)
                    assertEquals("keep", built.header("X-Test"))
                    assertEquals("bytes=10-", built.header("Range"))
                    assertEquals(expected.noStore, built.cacheControl.noStore)
                    assertEquals(expected.singleExchange, built.tag(SiteExchangePermit::class.java) != null)
                    assertEquals(expected.hasBody, built.body != null)
                    built.body?.let { body ->
                        assertTrue(body.isOneShot())
                        assertEquals("sample", Buffer().also { body.writeTo(it) }.readUtf8())
                    }
                }.enqueue()
                assertEquals(1, calls)
            }
        }
    }

    @Test
    fun callbackExceptionsAreNotReplacedOrRetried() {
        val request = source.copy(method = SiteHttpMethod.POST)
        for (failure in listOf(IOException("enqueue failed"), CancellationException("cancelled"))) {
            var calls = 0
            val exchange = NativeSiteExchange(request, request.url, sessions, false) { _, _, _, _ ->
                calls++
                throw failure
            }
            assertSame(failure, assertThrows(failure.javaClass) { exchange.enqueue() })
            assertEquals(1, calls)
        }
        val malformed = request.copy(headers = mapOf("X-Bad" to "\n"))
        assertThrows(IllegalArgumentException::class.java) {
            NativeSiteExchange(malformed, malformed.url, sessions, false) { _, _, _, _ ->
                error("invalid header must stop before dispatch")
            }.enqueue()
        }
    }

    @Test
    fun typedAndTransportFailureChainsPreserveIdentityAndDiagnosticPriority() {
        val cancelled = SiteAuthCancelledException(siteId = SiteId.IWARA)
        val quota = SiteException.QuotaExceeded()
        for (chain in listOf(
            listOf(SSLException("tls"), quota),
            listOf(UnknownHostException(), CertificateException()),
            listOf(SocketTimeoutException(), cancelled),
            List(12) { IOException() },
        )) {
            val expected = kotlinFailure(chain)
            if (RustParsers.available) assertEquals(expected, nativeFailure(chain))
        }
        assertSame(quota, SiteHttpErrorMapper.fromThrowable(IOException(quota)))
        val mapped = SiteHttpErrorMapper.fromThrowable(IOException(cancelled))
        assertTrue(mapped is SiteException.Cancelled)
        assertEquals(SiteId.IWARA, mapped.siteId)
        val cancellation = CancellationException("cancelled")
        assertSame(cancellation, assertThrows(CancellationException::class.java) {
            SiteHttpErrorMapper.fromThrowable(cancellation)
        })
        val wrapper = IOException()
        val nested = CertificateException()
        wrapper.initCause(nested)
        nested.initCause(wrapper)
        assertTrue(SiteHttpErrorMapper.isTlsFailure(wrapper))
    }

    @Test
    fun rejectedMediaOnlyRefreshesForLiveRetriableRequests() {
        for (code in listOf(200, 302, 401, 403, 404, 410, 429, 500)) {
            for (mask in 0..7) {
                val reject = code in MediaRedirectCache.INVALIDATION_CODES
                assertEquals(
                    RedirectDecision(reject, reject && mask == 3),
                    redirectDecision(code, mask and 1 != 0, mask and 2 != 0, mask and 4 != 0),
                )
            }
        }
    }

    @Test
    fun rawReportedAndCheckedStatusesAgreeIncludingBrowserValidation() {
        val statuses = listOf(100, 199, 200, 204, 299, 300, 302, 399, 400, 401, 403, 404, 429, 500, 503, 509, 599)
        for (check in listOf(null, false, true)) for (reporter in listOf(false, true)) for (status in statuses) {
            val expected = kotlinResponsePlan(status, check, reporter)
            if (RustParsers.available) assertEquals(expected, nativeResponsePlan(status, check, reporter))
            assertEquals(expected, responsePlan(status, check, reporter))
        }
    }
}
