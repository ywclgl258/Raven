package com.raven.app.core.database

import com.raven.app.core.common.RustParsers

internal object LibrarySearchIndex {
    // Decode the entire command list before executing any SQL on the Rust connection.
    internal enum class Batch(val command: Int, val statements: Int) {
        FROM_8(8, 53), FROM_9(9, 3), FROM_10(10, 101), FROM_11(11, 8),
        INSTALL(12, 42), DROP(13, 42), REBUILD(14, 15),
    }

    internal fun nativeStatements(batch: Batch): List<String>? = RustParsers.request(50, {
        int(batch.command)
    }) {
        require(int() == batch.statements)
        List(batch.statements) { text().also { require(it.isNotBlank()) } }
    }
}
