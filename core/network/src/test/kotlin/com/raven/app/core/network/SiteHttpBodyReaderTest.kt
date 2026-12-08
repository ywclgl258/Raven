package com.raven.app.core.network

import java.io.IOException
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SiteHttpBodyReaderTest {

    @Test
    fun `reads bodies within the cap and rejects oversize payloads`() {
        val payload = "hello".encodeToByteArray()
        assertArrayEquals(payload, readBoundedBytes("hello".toResponseBody(), payload.size.toLong()))
        assertThrows(IOException::class.java) {
            readBoundedBytes("hello".toResponseBody(), payload.size.toLong() - 1)
        }
    }
}
