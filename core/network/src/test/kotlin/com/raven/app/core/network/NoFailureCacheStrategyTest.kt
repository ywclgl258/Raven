package com.raven.app.core.network

import android.content.ContextWrapper
import coil3.annotation.ExperimentalCoilApi
import coil3.network.CacheStrategy
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.request.Options
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoilApi::class)
class NoFailureCacheStrategyTest {

    private fun options() = Options(ContextWrapper(null))
    private fun request(url: String = "https://cdn.example/cover.jpg") = NetworkRequest(url)
    private fun response(code: Int, headers: NetworkHeaders = NetworkHeaders.EMPTY) =
        NetworkResponse(code = code, headers = headers, body = null)

    @Test
    fun readReturnsOnly2xxCacheEntriesAndBypassesErrors() = runTest {
        val req = request()
        val ok = response(200)
        assertSame(ok, NoFailureCacheStrategy.read(ok, req, options()).response)
        val created = response(201)
        assertSame(created, NoFailureCacheStrategy.read(created, req, options()).response)

        for (code in listOf(301, 403, 404, 410, 500, 503)) {
            val res = NoFailureCacheStrategy.read(response(code), req, options())
            assertSame("Expected cache miss for HTTP $code", req, res.request)
            assertNull(res.response)
        }
    }

    @Test
    fun writePersistsOnly2xxAndMerges304Over2xx() = runTest {
        val req = request()
        val ok = response(200, NetworkHeaders.Builder().set("ETag", "\"v1\"").set("X-Old", "keep").build())
        assertSame(ok, NoFailureCacheStrategy.write(null, req, ok, options()).response)

        for (code in listOf(301, 404, 410, 502)) {
            assertEquals(
                CacheStrategy.WriteResult.DISABLED,
                NoFailureCacheStrategy.write(null, req, response(code), options()),
            )
        }

        val notModified = response(304, NetworkHeaders.Builder().set("X-New", "fresh").build())
        val merged = NoFailureCacheStrategy.write(ok, req, notModified, options()).response
        assertTrue(merged != null)
        assertEquals(304, merged!!.code)
        assertEquals("\"v1\"", merged.headers["ETag"])
        assertEquals("keep", merged.headers["X-Old"])
        assertEquals("fresh", merged.headers["X-New"])
        assertNull(merged.body)

        // 304 over a poisoned non-2xx cache entry must not persist.
        assertEquals(
            CacheStrategy.WriteResult.DISABLED,
            NoFailureCacheStrategy.write(response(410), req, notModified, options()),
        )
    }
}
