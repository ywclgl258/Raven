package com.raven.app.core.common

/** Reuses the resident dictionary's ordered mapping, including phrase exceptions. */
object ChineseScriptNormalizer {
    fun toSimplified(text: String): String = convert(text, traditional = false)

    fun toTraditional(text: String): String = convert(text, traditional = true)

    private fun convert(text: String, traditional: Boolean): String {
        if (text.none { it.code >= 0x3400 }) return text
        val converted = buildString(text.length) {
            // The ordered, length-preserving phrase table has a bounded dependency on neighbours.
            text.forEachNativeTextWindow(256) { value, _, from, limit ->
                val normalized = checkNotNull(RustParsers.request(840, {
                    flag(traditional)
                    bytes(value.toByteArray())
                }) { text() }) { "Chinese normalization unavailable" }
                check(normalized.length == value.length)
                for (index in from until limit) {
                    val original = value[index]
                    append(if (original.isSurrogate()) original else normalized[index])
                }
            }
        }
        return if (converted == text) text else converted
    }
}
