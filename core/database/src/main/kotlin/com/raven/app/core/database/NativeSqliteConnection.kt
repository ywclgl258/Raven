package com.raven.app.core.database

import com.raven.app.core.common.RustParsers
import java.io.Closeable

/**
 * P4 step 3: JNI handle to the Rust-owned SQLite connection layer (operations 550..557,
 * available only when the host library was built with the `sqlite` feature). Responses start
 * with a status flag; SQLite failures surface as [IllegalStateException] with the native
 * message instead of an empty result. Nothing in production calls this yet.
 */
internal class NativeSqliteConnection private constructor(private val handle: Int) : Closeable {
    fun execute(sql: String, params: List<Any?> = emptyList()): Int =
        outcome(551, { text(sql); writeParams(params) }) { int() }

    fun query(sql: String, params: List<Any?> = emptyList()): List<List<Any?>> =
        outcome(552, { text(sql); writeParams(params) }) {
            List(count(Int.SIZE_BYTES)) {
                List(count(Int.SIZE_BYTES)) { readSqlValue() }
            }
        }

    fun takeCommittedChanges(): List<String> =
        outcome(554, {}) { List(count(Int.SIZE_BYTES)) { text() } }

    fun snapshotTo(path: String) {
        outcome(555, { text(path) }) {}
    }

    fun integrityCheck(): String = outcome(556, {}) { text() }

    fun walCheckpointTruncate(): Triple<Int, Int, Int> =
        outcome(557, {}) { Triple(int(), int(), int()) }

    override fun close() {
        outcome(553, {}) { flag() }
    }

    private inline fun <T> outcome(
        operation: Int,
        crossinline write: RustParsers.Packet.() -> Unit,
        crossinline read: RustParsers.Frame.() -> T,
    ): T {
        val result = RustParsers.request(operation, {
            int(handle)
            write()
        }) {
            if (!flag()) error(text())
            read()
        } ?: error("native SQLite connection unavailable for operation $operation")
        return result
    }

    companion object {
        fun openInMemory(): NativeSqliteConnection = open("")

        fun open(path: String): NativeSqliteConnection {
            val handle = RustParsers.request(550, { text(path) }) {
                if (!flag()) error(text())
                int()
            } ?: error("native SQLite connection unavailable for operation 550")
            return NativeSqliteConnection(handle)
        }
    }
}

private const val TAG_NULL = 0
private const val TAG_INTEGER = 1
private const val TAG_REAL = 2
private const val TAG_TEXT = 3
private const val TAG_BLOB = 4

private fun RustParsers.Packet.writeParams(params: List<Any?>) {
    int(params.size)
    params.forEach { value ->
        when (value) {
            null -> int(TAG_NULL)
            is Int -> {
                int(TAG_INTEGER)
                long(value.toLong())
            }
            is Long -> {
                int(TAG_INTEGER)
                long(value)
            }
            is Float -> {
                int(TAG_REAL)
                long(value.toDouble().toRawBits())
            }
            is Double -> {
                int(TAG_REAL)
                long(value.toRawBits())
            }
            is String -> {
                int(TAG_TEXT)
                text(value)
            }
            is ByteArray -> {
                int(TAG_BLOB)
                bytes(value)
            }
            else -> error("unsupported SQLite parameter type ${value::class.simpleName}")
        }
    }
}

private fun RustParsers.Frame.readSqlValue(): Any? = when (int()) {
    TAG_NULL -> null
    TAG_INTEGER -> long()
    TAG_REAL -> Double.fromBits(long())
    TAG_TEXT -> text()
    TAG_BLOB -> bytes()
    else -> error("unknown SQLite value tag")
}
