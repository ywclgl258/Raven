package com.raven.app

import android.os.Debug
import android.os.SystemClock
import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.RustParsers
import java.net.InetAddress
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

private data class Projection(val elapsedUs: Long, val allocated: Long, val result: List<String>)

private fun allocated() = checkNotNull(Debug.getRuntimeStat("art.gc.bytes-allocated")).toLong()

private fun RustParsers.Frame.directory(): List<String> {
    check(flag())
    return buildList {
        while (hasRemaining()) {
            add(int().toString())
            repeat(4) { add(text()) }
        }
    }
}

private fun project(packet: ByteArray, size: Int, direct: Boolean): Projection {
    val before = allocated()
    val start = SystemClock.elapsedRealtimeNanos()
    val handle = NativeHttpBridge.open(packet)
    check(handle > 0)
    val result = try {
        val head = checkNotNull(NativeHttpBridge.next(handle, 5000))
        check(head.first().toInt() == NativeHttpBridge.EVENT_HEAD_V2)
        if (direct) {
            val projection = NativeHttpBridge.fetchAndParse(
                NativeHttpBridge.EMPTY_BYTES, parseOp = 30, openedStream = handle, maxBodyBytes = size.toLong(),
            )
            check(projection.fallbackBody == null)
            checkNotNull(RustParsers.decodeFrame(30, checkNotNull(projection.parsedFrame)) { directory() })
        } else {
            val bytes = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val read = NativeHttpBridge.readInto(handle, bytes, offset, size - offset, 5000)
                check(read > 0)
                offset += read
            }
            checkNotNull(RustParsers.parseText(30, bytes.decodeToString()) { directory() })
        }
    } finally {
        NativeHttpBridge.close(handle)
    }
    val us = (SystemClock.elapsedRealtimeNanos() - start) / 1000
    return Projection(us, allocated() - before, result)
}

internal fun comparePublicPipeline(report: (String) -> Unit) {
    RustParsers.loadOrThrow()
    val padding = "x".repeat(768)
    val body = (1..512).joinToString(",", "[", "]") {
        """{"name":"tag_$it","count":$it,"description":"$padding"}"""
    }
    MockWebServer().use { server ->
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val packet = checkNotNull(RustParsers.encodePacket {
            int(NativeHttpBridge.MODE_LAN_OR_LOOPBACK_HTTP)
            text("http://127.0.0.1:${server.port}/tags")
            text("GET")
            int(2000)
            int(5000)
            int(body.length)
            flag(false)
            flag(false)
            long(NativeHttpBridge.currentGeneration())
            long(0L)
            flag(false)
            text("")
            strings(listOf("127.0.0.1"))
            int(0)
            int(10000)
        })
        val rounds = 9
        repeat(rounds * 2) { server.enqueue(MockResponse().setBody(body)) }
        repeat(rounds) { round ->
            val first = project(packet, body.length, round % 2 == 0)
            val second = project(packet, body.length, round % 2 != 0)
            check(first.result.size == 512 * 5 && first.result == second.result)
            val buffered = if (round % 2 == 0) second else first
            val direct = if (round % 2 == 0) first else second
            report("asmr100|$round|${body.length}|${buffered.elapsedUs}|${direct.elapsedUs}|${buffered.allocated}|${direct.allocated}")
        }
    }
}
