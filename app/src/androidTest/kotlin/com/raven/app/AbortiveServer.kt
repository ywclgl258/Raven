package com.raven.app

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Loopback cleartext helpers for controlled device scenarios. Debug builds allow cleartext on
 * localhost. Every accepted connection is served on its own thread so one stalled or reset peer
 * can never block the next request.
 */
internal object ControlledLoopback {
    val loopback: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    fun socket(backlog: Int = 50): ServerSocket = ServerSocket(0, backlog, loopback)

    fun readHead(peer: java.net.Socket): String {
        peer.soTimeout = 2_000
        val input = peer.getInputStream()
        val buffer = ByteArray(1024)
        var head = ""
        while (head.length < 8_192 && !head.contains("\r\n\r\n")) {
            val read = input.read(buffer)
            if (read < 0) break
            head += String(buffer, 0, read, Charsets.UTF_8)
        }
        return head
    }
}

/** Accepts a connection, consumes the request head, then aborts with a TCP reset. */
internal class AbortiveServer : Closeable {
    private val socket = ControlledLoopback.socket()
    private val accepted = AtomicInteger()
    val errors: MutableList<String> = CopyOnWriteArrayList()

    val port: Int get() = socket.localPort

    private val worker = Thread(Runnable { serve() }, "controlled-abortive").apply {
        isDaemon = true
        start()
    }

    private fun serve() {
        while (!socket.isClosed) {
            val peer = try {
                socket.accept()
            } catch (error: IOException) {
                errors += error.javaClass.simpleName
                null
            } ?: continue
            accepted.incrementAndGet()
            Thread(Runnable { reset(peer) }, "controlled-abortive-conn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun reset(peer: java.net.Socket) {
        try {
            ControlledLoopback.readHead(peer)
            peer.setSoLinger(true, 0)
        } catch (error: IOException) {
            errors += error.javaClass.simpleName
        } finally {
            try {
                peer.close()
            } catch (error: IOException) {
                errors += error.javaClass.simpleName
            }
        }
    }

    fun acceptedCount(): Int = accepted.get()

    override fun close() {
        socket.close()
        worker.join(1_000)
    }
}

/** Accepts a connection, reads the request head, then withholds the response until the peer gives up. */
internal class StallingServer(private val holdMs: Long = 2_500L) : Closeable {
    private val socket = ControlledLoopback.socket()
    private val accepted = AtomicInteger()
    val errors: MutableList<String> = CopyOnWriteArrayList()

    val port: Int get() = socket.localPort

    private val worker = Thread(Runnable { serve() }, "controlled-stalling").apply {
        isDaemon = true
        start()
    }

    private fun serve() {
        while (!socket.isClosed) {
            val peer = try {
                socket.accept()
            } catch (error: IOException) {
                errors += error.javaClass.simpleName
                null
            } ?: continue
            accepted.incrementAndGet()
            Thread(Runnable { stall(peer) }, "controlled-stalling-conn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun stall(peer: java.net.Socket) {
        try {
            ControlledLoopback.readHead(peer)
            peer.soTimeout = holdMs.toInt()
            val input = peer.getInputStream()
            val buffer = ByteArray(1024)
            // No response is written: the peer must hit its own timeout and close the socket.
            while (input.read(buffer) >= 0) {
                if (peer.isClosed) break
            }
        } catch (error: IOException) {
            errors += error.javaClass.simpleName
        } finally {
            try {
                peer.close()
            } catch (error: IOException) {
                errors += error.javaClass.simpleName
            }
        }
    }

    fun acceptedCount(): Int = accepted.get()

    override fun close() {
        socket.close()
        worker.join(1_000)
    }
}

/** Answers with a declared 2048-byte body after writing only 1024 bytes, then closes at once. */
internal class TruncatedServer : Closeable {
    private val socket = ControlledLoopback.socket()
    private val accepted = AtomicInteger()
    val errors: MutableList<String> = CopyOnWriteArrayList()

    val port: Int get() = socket.localPort

    private val worker = Thread(Runnable { serve() }, "controlled-truncated").apply {
        isDaemon = true
        start()
    }

    private fun serve() {
        while (!socket.isClosed) {
            val peer = try {
                socket.accept()
            } catch (error: IOException) {
                errors += error.javaClass.simpleName
                null
            } ?: continue
            accepted.incrementAndGet()
            Thread(Runnable { answer(peer) }, "controlled-truncated-conn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun answer(peer: java.net.Socket) {
        try {
            val head = ControlledLoopback.readHead(peer)
            val out = peer.getOutputStream()
            val json = "{\"code\":200,\"results\":{}}".toByteArray()
            if (head.contains("/system/")) {
                out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n" +
                        "Content-Length: " + json.size + "\r\n\r\n").toByteArray(),
                )
                out.write(json)
            } else {
                out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n" +
                        "Content-Length: 2048\r\n\r\n").toByteArray(),
                )
                out.write(ByteArray(1024))
            }
            out.flush()
        } catch (error: IOException) {
            errors += error.javaClass.simpleName
        } finally {
            try {
                peer.close()
            } catch (error: IOException) {
                errors += error.javaClass.simpleName
            }
        }
    }

    fun acceptedCount(): Int = accepted.get()

    override fun close() {
        socket.close()
        worker.join(1_000)
    }
}
