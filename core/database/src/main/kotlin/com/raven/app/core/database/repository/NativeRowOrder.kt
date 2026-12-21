package com.raven.app.core.database.repository

import com.raven.app.core.common.RustParsers

/** Null plan means unsupported input. Null changes indicate an invalid move. */
internal class RowOrder<T>(val changes: List<Pair<T, Int>>?)

internal fun <T> nativeRowOrder(
    existing: List<T>,
    keys: List<Pair<String, String>>,
    delta: Int,
    key: (T) -> Pair<String, String>,
    position: (T) -> Int,
): RowOrder<T>? = RustParsers.request(501, {
    int(delta)
    int(existing.size)
    existing.forEach { row ->
        val (first, second) = key(row)
        text(first)
        text(second)
        int(position(row))
    }
    int(keys.size)
    keys.forEach { (first, second) ->
        text(first)
        text(second)
    }
}) {
    val size = int()
    if (size == -1 && delta != 0) return@request RowOrder(null)
    require(size in 0..existing.size)
    val used = BooleanArray(existing.size)
    var previous = -1
    RowOrder(List(size) {
        val source = int()
        val destination = int()
        require(source in existing.indices && !used[source])
        require(destination in existing.indices && destination > previous)
        used[source] = true
        previous = destination
        existing[source] to destination
    })
}
