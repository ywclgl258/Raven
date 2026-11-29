package com.raven.app.core.media.cast

import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LanCastOfflineRelayTest {
    @Test
    fun `closing a relay disconnects a renderer waiting for offline bytes`() {
        val opened = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val bodyClosed = CountDownLatch(1)
        val opener = object : LanCastSourceOpener {
            override val rootUri = "https://fixture.invalid/offline.mp4"
            override val isHls = false

            override fun knownLength(uri: String) = 128L

            override fun open(uri: String, position: Long, length: Long) = object : LanCastByteSource {
                override val availableLength = 128L
                override val totalLength = 128L
                override val contentType = "video/mp4"
                override val resolvedUri: String? = null

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    opened.countDown()
                    check(releaseRead.await(5, TimeUnit.SECONDS))
                    return -1
                }

                override fun close() = bodyClosed.countDown()
            }

            override fun close() = releaseRead.countDown()
        }
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)) as Inet4Address
        val proxy = LanCastHttpProxy(
            io = Dispatchers.IO,
            bindForRenderer = { LanCastBinding(loopback, 32) },
            peerAllowed = { _, peer -> peer == loopback },
        )
        proxy.start(opener, null, loopback).use { session ->
            val uri = URI(session.url)
            Socket().use { renderer ->
                renderer.connect(InetSocketAddress(loopback, uri.port), 2_000)
                renderer.soTimeout = 2_000
                renderer.getOutputStream().write(
                    "GET ${uri.rawPath} HTTP/1.1\r\nHost: ${uri.authority}\r\n\r\n".toByteArray(Charsets.US_ASCII),
                )
                assertTrue("The renderer must be waiting for bytes before teardown", opened.await(2, TimeUnit.SECONDS))
                session.close()
                assertEquals("The relay must close the active client socket", -1, renderer.getInputStream().read())
                assertTrue("The relay must release the open stream", bodyClosed.await(2, TimeUnit.SECONDS))
            }
        }
    }
}
