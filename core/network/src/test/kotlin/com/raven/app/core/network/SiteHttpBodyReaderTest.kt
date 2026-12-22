package com.raven.app.core.network

import java.io.IOException
import okhttp3.MediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SiteHttpBodyReaderTest {

    @Test
    fun unknownLengthBodiesAreReadWithinTheLimit() {
        val payload = "hello-world".encodeToByteArray()
        val body = object : ResponseBody() {
            override fun contentType(): MediaType? = null
            override fun contentLength(): Long = -1L
            override fun source(): BufferedSource = Buffer().write(payload)
        }
        assertArrayEquals(payload, readBoundedBytes(body, payload.size.toLong()))
        assertThrows(IOException::class.java) {
            readBoundedBytes("hello-world".toResponseBody(), payload.size.toLong() - 1)
        }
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
