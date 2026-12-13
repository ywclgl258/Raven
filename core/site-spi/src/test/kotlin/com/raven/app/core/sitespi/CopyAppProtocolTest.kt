package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyAppProtocolTest {
    private val site = SiteId.MANGACOPY
    private val protocol = CopyAppProtocol

    @Test
    fun dateAndAnonymousHeadersUseTheSameUtcEightBoundary() {
        assertEquals("1970.01.01", protocol.utc8Date(57_599_999L))
        val store = InMemorySiteSessionStore()
        val identity = protocol.stableDeviceIdentity(store, site)
        assertEquals(identity, protocol.stableDeviceIdentity(store, site))
        assertEquals(16, identity.first.length)
        assertEquals(16, identity.second.length)
        val headers = protocol.buildCopyAppHeaders(
            device = identity.first, pseudoId = identity.second, epochMillis = 57_600_000L,
        )
        assertEquals("1970.01.02", headers["dt"])
        assertEquals("57600", headers["X-Auth-Timestamp"])
        assertEquals(identity.first, headers["device"])
        assertEquals(identity.second, headers["pseudoid"])
        assertFalse("Authorization" in headers)
    }

    @Test
    fun discoveryDoesNotGrantAccountAccess() {
        val pinned = listOf("api.example.test")
        assertTrue(protocol.isPinnedApiHost(" API.Example.Test ", pinned))
        assertFalse(protocol.isPinnedApiHost("images.api.example.test", pinned))
        assertTrue(protocol.isValidDiscoveredHost("images.example.test"))
        assertFalse(protocol.isValidDiscoveredHost(""))
        assertFalse(protocol.isValidDiscoveredHost("127.0.0.1"))
        assertFalse(protocol.isValidDiscoveredHost("example.test/path"))
        val store = InMemorySiteSessionStore()
        assertTrue(protocol.accountHeaders(store, site, null, false, "changed").isEmpty())
        assertTrue(protocol.accountHeaders(store, site, null, true, "changed").isEmpty())
    }

    @Test
    fun errorsDistinguishExpiredSessionAndBlockedRequests() {
        assertNull(protocol.parseApiErrorOrNull(200, "", site))
        assertTrue(protocol.parseApiErrorOrNull(401, "", site) is SiteException.AuthRequired)
        assertTrue(protocol.parseApiErrorOrNull(210, "", site) is SiteException.Forbidden)
        assertTrue(protocol.parseApiErrorOrNull(500, "bad response", site) is SiteException.ParseError)
    }
}
