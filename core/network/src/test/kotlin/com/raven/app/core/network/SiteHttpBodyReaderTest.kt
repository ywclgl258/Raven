package com.raven.app.core.network

import java.io.IOException
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class SiteHttpBodyReaderTest {

    @Test
    fun nativeBytesAreReusedOnlyWithinTheRequestedLimit() {
        val payload = "hello".encodeToByteArray()
        val body = PublicResponseBody(payload, null)
        assertSame(payload, readBoundedBytes(body, 5))
        assertThrows(IOException::class.java) { readBoundedBytes(body, 4) }
        assertArrayEquals(payload, body.bytes())
    }

    @Test
    fun `reads bodies within the cap and rejects oversize payloads`() {
        val payload = "hello".encodeToByteArray()
        assertArrayEquals(payload, readBoundedBytes("hello".toResponseBody(), payload.size.toLong()))
        assertThrows(IOException::class.java) {
            readBoundedBytes("hello".toResponseBody(), payload.size.toLong() - 1)
        }
    }
}
