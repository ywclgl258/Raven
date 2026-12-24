package com.raven.app.core.common

import java.nio.ByteBuffer

/**
 * Natural alphanumeric comparator (e.g., `page2.jpg` < `page10.jpg`, `001.png` == numeric magnitude of `1.png`).
 * Case-insensitive primary pass with deterministic tie-breaking.
 */
object NaturalSortComparator : Comparator<String> {
    private const val MAX_NAMES = 65_536
    private const val MAX_COMPACT_BYTES = 2 shl 20
    private const val MAX_TOKEN_BYTES = 16 shl 20
    private const val TOKENIZED_UTF16 = 0x0000FFFE
    private val tokenRegex = Regex("\\d+|\\D+")

    override fun compare(a: String?, b: String?): Int {
        if (a === b) return 0
        if (a == null) return -1
        if (b == null) return 1

        return compareKeys(tokens(a), tokens(b), a, b)
    }

    private fun tokens(value: String) = tokenRegex.findAll(value.lowercase()).map { it.value }.toList()

    internal fun order(names: List<String>): IntArray {
        if (names.size < 2) return IntArray(names.size) { it }
        if (names.size > MAX_NAMES) return kotlinOrder(names).toIntArray()
        if (fitsCompact(names)) {
            val compact = RustParsers.naturalOrder(names)
            return checkNotNull(compact) { "Rust natural sort (op 5) unavailable" }
        }

        // ART and JVM regexes can split Unicode digits differently.
        val keys = names.map(::tokens)
        // Header and count, then two ints per row and token, plus raw UTF-16 payloads.
        val size = 8L + names.indices.sumOf { i ->
            8L + 2L * names[i].length + keys[i].sumOf { 8L + 2L * it.length }
        }
        if (size > MAX_TOKEN_BYTES) return kotlinOrder(names, keys).toIntArray()

        val ordered = RustParsers.largeRequest(5, {
            int(TOKENIZED_UTF16)
            int(names.size)
            names.forEachIndexed { i, raw ->
                utf16(raw)
                int(keys[i].size)
                keys[i].forEach { part ->
                    flag(part[0].isDigit())
                    utf16(part)
                }
            }
        }) {
            val seen = BooleanArray(names.size)
            IntArray(names.size) {
                val index = int()
                require(index in names.indices && !seen[index])
                seen[index] = true
                index
            }
        }
        return checkNotNull(ordered) { "Rust tokenized natural sort (op 5) unavailable" }
    }

    private fun fitsCompact(names: List<String>): Boolean {
        var size = 0L
        return names.all { name ->
            if (needsPlatformTokens(name)) return@all false
            val lowerLength = name.lowercase().length
            size += 2L * (2L + name.length + lowerLength)
            lowerLength <= Char.MAX_VALUE.code && size <= MAX_COMPACT_BYTES
        }
    }

    private fun RustParsers.Packet.utf16(value: String) {
        // A charset encoder would replace unpaired surrogate code units.
        val buffer = ByteBuffer.allocate(value.length * Char.SIZE_BYTES)
        buffer.asCharBuffer().put(value)
        bytes(buffer.array())
    }

    private fun needsPlatformTokens(name: String): Boolean =
        name.length > Char.MAX_VALUE.code || name.any { it.isSurrogate() || (it > '9' && it.isDigit()) }

    internal fun kotlinOrder(names: List<String>): List<Int> = kotlinOrder(names, names.map(::tokens))

    private fun kotlinOrder(names: List<String>, keys: List<List<String>>): List<Int> {
        return names.indices.sortedWith { a, b -> compareKeys(keys[a], keys[b], names[a], names[b]) }
    }

    private fun compareKeys(left: List<String>, right: List<String>, a: String, b: String): Int {
        val limit = minOf(left.size, right.size)

        for (i in 0 until limit) {
            val x = left[i]
            val y = right[i]
            val cmp = if (x[0].isDigit() && y[0].isDigit()) {
                val nx = x.trimStart('0').ifEmpty { "0" }
                val ny = y.trimStart('0').ifEmpty { "0" }
                val lenCmp = nx.length.compareTo(ny.length)
                if (lenCmp != 0) lenCmp else nx.compareTo(ny)
            } else {
                x.compareTo(y)
            }
            if (cmp != 0) return cmp
        }

        val sizeCmp = left.size.compareTo(right.size)
        return if (sizeCmp != 0) sizeCmp else a.compareTo(b)
    }
}

/** Sort one batch across JNI and retain the original order of equal labels. */
fun <T> List<T>.sortedByNaturalName(name: (T) -> String): List<T> {
    if (size < 2) return toList()
    val items = if (this is RandomAccess) this else toList()
    val names = items.map(name)
    return NaturalSortComparator.order(names).map(items::get)
}
