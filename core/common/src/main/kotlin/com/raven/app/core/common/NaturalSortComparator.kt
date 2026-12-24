package com.raven.app.core.common

/**
 * Natural alphanumeric comparator (e.g., `page2.jpg` < `page10.jpg`, `001.png` == numeric magnitude of `1.png`).
 * Case-insensitive primary pass with deterministic tie-breaking.
 */
object NaturalSortComparator : Comparator<String> {
    private val tokenRegex = Regex("\\d+|\\D+")

    override fun compare(a: String?, b: String?): Int {
        if (a === b) return 0
        if (a == null) return -1
        if (b == null) return 1

        return compareKeys(tokens(a), tokens(b), a, b)
    }

    private fun tokens(value: String) = tokenRegex.findAll(value.lowercase()).map { it.value }.toList()

    internal fun order(names: List<String>): IntArray {
        RustParsers.naturalOrder(names)?.let { return it }
        // The compact bridge excludes surrogates and non-ASCII digits. Supply
        // the runtime's token boundaries because ART and JVM regexes differ.
        if (names.size <= 65_536 && names.any(::needsPlatformTokens)) {
            RustParsers.request(5, {
                int(0x0000FFFF) // Empty original with an impossible lowercase length.
                int(names.size)
                names.forEach { raw ->
                    text(raw)
                    val parts = tokens(raw)
                    int(parts.size)
                    parts.forEach { part ->
                        flag(part[0].isDigit())
                        text(part)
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
            }?.let { return it }
        }
        // An oversized or unencodable batch must still sort as a single list.
        return kotlinOrder(names).toIntArray()
    }

    private fun needsPlatformTokens(name: String): Boolean =
        name.length > Char.MAX_VALUE.code || name.any { it.isSurrogate() || (it > '9' && it.isDigit()) }

    internal fun kotlinOrder(names: List<String>): List<Int> {
        val keys = names.map(::tokens)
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
