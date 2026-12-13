package com.raven.app.core.sitespi

import java.io.DataInputStream
import java.io.DataOutputStream

/** Protocol v1. The host enforces its own bounds even when a worker sends invalid frames. */
class SiteWire(private val input: DataInputStream, private val output: DataOutputStream) {
    fun readBytes(limit: Int): ByteArray {
        val size = input.readInt()
        require(size in 1..limit)
        return ByteArray(size).also(input::readFully)
    }

    fun writeBytes(bytes: ByteArray, limit: Int) {
        require(bytes.size in 1..limit)
        output.writeInt(bytes.size)
        output.write(bytes)
    }

    fun send(first: String, second: String) {
        output.writeUTF(first)
        output.writeUTF(second)
        output.flush()
    }

    companion object {
        const val MAX_WORKER = 8 * 1024 * 1024
        const val MAX_SITE = 1024 * 1024
        const val MAX_BODY = 4 * 1024 * 1024
        const val MAX_RESULT = 2 * 1024 * 1024
    }
}
