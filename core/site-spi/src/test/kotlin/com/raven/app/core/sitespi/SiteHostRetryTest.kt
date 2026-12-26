package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteHostRetryTest {
    private val site = SiteId.MISSAV

    @Test
    fun retryWithLeasePrefersFirstErrorAndReportsHealth() = runTest {
        val successes = mutableListOf<String>()
        val failures = mutableListOf<String>()
        val router = object : HostRouter {
            override fun candidateHosts(): List<String> = listOf("a.test", "b.test")
            override fun rewriteUrl(url: String, host: String): String = url
            override suspend fun activeHost(routeKey: String): String = "a.test"
            override fun reportHostSuccess(host: String, routeKey: String) {
                successes += host
            }
            override fun reportHostFailure(host: String, routeKey: String, cause: Throwable?) {
                failures += host
            }
            override fun diagnostics(): HostRouterDiagnostics = HostRouterDiagnostics(candidateHosts(), "a.test")
        }

        val err = runCatching {
            router.retryWithLease(
                routeKey = "r1",
                hosts = listOf("a.test", "b.test"),
                preferFirstError = true,
                fallbackError = { SiteException.Network("fallback", site) },
            ) { host ->
                if (host == "a.test") throw SiteException.Forbidden(false, "first", site)
                throw SiteException.Network("second", site)
            }
        }.exceptionOrNull()
        assertTrue(err is SiteException.Forbidden)
        assertEquals(listOf("a.test", "b.test"), failures)
        assertTrue(successes.isEmpty())

        val result = router.retryWithLease(
            routeKey = "r1",
            hosts = listOf("a.test", "b.test"),
            accept = { it != null },
            fallbackError = { SiteException.Network("fallback", site) },
        ) { host ->
            if (host == "a.test") null else "ok"
        }
        assertEquals("ok", result)
        assertEquals(listOf("b.test"), successes)
    }

    @Test
    fun retryAcrossHostsRethrowsCancellationAndNonRetryableErrors() = runTest {
        val cancellation = CancellationException("stop")
        val attempted = mutableListOf<String>()
        val cancelled = runCatching {
            retryAcrossHosts(
                hosts = listOf("a.test", "b.test"),
                fallbackError = { SiteException.Network("fallback", site) },
            ) { host ->
                attempted += host
                throw cancellation
            }
        }.exceptionOrNull()
        assertSame(cancellation, cancelled)
        assertEquals(listOf("a.test"), attempted)

        val siteCancelled = SiteException.Cancelled("switched", site)
        val switched = runCatching {
            retryAcrossHosts(
                hosts = listOf("a.test", "b.test"),
                fallbackError = { SiteException.Network("fallback", site) },
            ) { throw siteCancelled }
        }.exceptionOrNull()
        assertSame(siteCancelled, switched)

        val stopped = runCatching {
            retryAcrossHosts(
                hosts = listOf("a.test", "b.test"),
                shouldContinue = { it is SiteException.Network },
                fallbackError = { SiteException.Network("fallback", site) },
            ) { throw SiteException.NotFound("missing", site) }
        }.exceptionOrNull()
        assertTrue(stopped is SiteException.NotFound)

        val empty = runCatching {
            retryAcrossHosts<String>(
                hosts = emptyList(),
                fallbackError = { SiteException.Network("empty", site) },
            ) { "never" }
        }.exceptionOrNull()
        assertTrue(empty is SiteException.Network && empty.message == "empty")
    }
}
