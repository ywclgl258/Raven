package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which engine owns a request today. Anonymous, uncached PAGE, API, PROBE, IMAGE and MEDIA reads
 * are handed to the native transport; Range is permitted on IMAGE/MEDIA only. Any credential,
 * write, signed origin or isolated scope keeps every kind on OkHttp.
 */
class TransportOwnershipTest {
    private val sessions = InMemorySiteSessionStore()

    private fun nativeBudget(request: SiteHttpRequest, signed: Boolean = false): Int? {
        var budget: Int? = null
        NativeSiteExchange(request, request.url, sessions, signed) { built, _, _, _ ->
            budget = built.tag(NativePublicRead::class.java)?.limit
        }.enqueue()
        return budget
    }

    @Test
    fun transport_owner_by_request_kind() {
        // Request kinds the native transport owns today.
        val nativeOwned = setOf(
            SiteRequestKind.PAGE,
            SiteRequestKind.API,
            SiteRequestKind.PROBE,
            SiteRequestKind.IMAGE,
            SiteRequestKind.MEDIA,
        )
        val okHttpOwned = SiteRequestKind.entries - nativeOwned

        for (kind in SiteRequestKind.entries) {
            val request = SiteHttpRequest(
                url = "https://example.test/page",
                siteId = SiteId.IWARA,
                kind = kind,
                allowCache = false,
                maxResponseBytes = 1024,
            )
            val expected = if (RustParsers.available && kind in nativeOwned) 1024 else null
            assertEquals("anonymous read kind=$kind", expected, nativeBudget(request))
        }

        // The kinds still owned by OkHttp are the ones not yet migrated: keep them visible so
        // a migration that forgets to move a kind, or an accidental widening, fails loudly.
        for (kind in okHttpOwned) {
            assertEquals("kind $kind must stay OkHttp-owned until migrated", null, nativeBudget(
                SiteHttpRequest("https://example.test/media", SiteId.IWARA, kind = kind, allowCache = false),
            ))
        }

        // Any credential, write, signed source or isolated scope keeps every kind on OkHttp.
        // Range stays OkHttp-owned on PAGE/API/PROBE and enters native streaming on IMAGE/MEDIA.
        for (kind in SiteRequestKind.entries) {
            val base = SiteHttpRequest(
                "https://example.test/page",
                SiteId.IWARA,
                kind = kind,
                allowCache = false,
                maxResponseBytes = 1024,
            )
            assertEquals("signed kind=$kind", null, nativeBudget(base, signed = true))
            assertEquals("authEpoch kind=$kind", null, nativeBudget(base.copy(authEpoch = 0)))
            val rangeExpected = if (RustParsers.available && (kind == SiteRequestKind.IMAGE || kind == SiteRequestKind.MEDIA)) 1024 else null
            assertEquals("range kind=$kind", rangeExpected, nativeBudget(base.copy(rangeHeader = "bytes=0-1")))
            assertEquals("POST kind=$kind", null, nativeBudget(base.copy(method = SiteHttpMethod.POST)))
            assertEquals(
                "isolated kind=$kind",
                null,
                nativeBudget(base.copy(sessionScope = RequestSessionScope.ISOLATED)),
            )
        }
        sessions.saveCookies(SiteId.IWARA, mapOf("s" to "fixture"))
        assertEquals(null, nativeBudget(SiteHttpRequest("https://example.test/page", SiteId.IWARA, allowCache = false)))
    }

    @Test
    fun copy_route_isolated_across_redirects() {
        val api = "https://api.copy4000.com/api/v1/x".toHttpUrl()
        val mirror = "https://www.copymanga.com/comic/x".toHttpUrl()

        // Only the two copy sites, only while the switch is on, only on https:443 allow-listed hosts.
        assertTrue(useCopyDirect(true, SiteId.MANGACOPY, api))
        assertTrue(useCopyDirect(true, SiteId.MANGACOPY, mirror))
        assertTrue(useCopyDirect(true, SiteId.COPYNOVEL, api))
        assertFalse("switch off", useCopyDirect(false, SiteId.MANGACOPY, api))
        assertFalse("other site", useCopyDirect(true, SiteId.HANIME1, api))
        assertFalse("no site identity", useCopyDirect(true, null, api))

        // A redirect to a host outside the allow-list leaves the copy direct route.
        val redirected = "https://hanime1.me/watch?v=1".toHttpUrl()
        assertFalse("other site's host after redirect", useCopyDirect(true, SiteId.MANGACOPY, redirected))
        val unknownHost = "https://cdn.example.test/cover.jpg".toHttpUrl()
        assertFalse("unknown host after redirect", useCopyDirect(true, SiteId.MANGACOPY, unknownHost))
        assertFalse("plain http", useCopyDirect(true, SiteId.MANGACOPY, "http://api.copy4000.com/api/v1/x".toHttpUrl()))
        assertFalse(
            "non-default port",
            useCopyDirect(true, SiteId.MANGACOPY, "https://api.copy4000.com:8443/api/v1/x".toHttpUrl()),
        )
    }
}
