package com.raven.app.core.sitespi

/**
 * Pure-Kotlin Dean Edwards Packer decoder (`eval(function(p,a,c,k,e,...)` -> unpacked JS).
 * Supports bases 2..62 and performs single-pass token substitution so expanded dictionary values
 * are never re-substituted.
 *
 * Scanning state lives in [PackedCursor] so each parse step is a small unit instead of one
 * deeply nested loop (AGENTS.md §2.1/§2.2: 拆分而非堆叠分支).
 */
object Base62Packer {
    private const val DIGITS = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val EVAL_MARKER = "eval(function(p,a,c,k,e,"
    private val tokenRegex = Regex("\\b[0-9A-Za-z]+\\b")

    /**
     * Unpacks a single Dean Edwards packed block; returns [source] unchanged if not standard packed form.
     */
    fun unpack(source: String): String {
        val open = source.indexOf("}(")
        if (open < 0) return source
        return decodePacked(PackedCursor(source, open + 2)) ?: source
    }

    /**
     * Finds and unpacks every `eval(function(p,a,c,k,e,` block in an HTML/JS document.
     */
    fun unpackAll(html: String): List<String> {
        val results = mutableListOf<String>()
        var from = 0
        while (true) {
            val start = html.indexOf(EVAL_MARKER, from)
            if (start < 0) break
            val slice = html.substring(start)
            val unpacked = unpack(slice)
            if (unpacked !== slice) {
                results.add(unpacked)
            }
            from = start + EVAL_MARKER.length
        }
        return results
    }

    fun encodeBaseToken(value: Int, base: Int): String? {
        if (base !in 2..62 || value < 0) return null
        if (value == 0) return "0"
        var remaining = value
        val out = StringBuilder()
        while (remaining > 0) {
            out.append(DIGITS[remaining % base])
            remaining /= base
        }
        return out.reverse().toString()
    }

    private fun decodePacked(cursor: PackedCursor): String? {
        val payload = cursor.readQuoted() ?: return null
        val base = cursor.readNumber() ?: return null
        val count = cursor.readNumber() ?: return null
        cursor.skipToQuote()
        val words = cursor.readQuoted()?.split(PIPE) ?: return null
        if (base !in 2..62 || count < 0 || words.size < count) return null
        return substituteTokens(payload, words, count, base)
    }

    private fun substituteTokens(payload: String, words: List<String>, count: Int, base: Int): String {
        val replacements = HashMap<String, String>(count)
        for (index in 0 until count) {
            val word = words[index]
            if (word.isEmpty()) continue
            val token = encodeBaseToken(index, base) ?: continue
            replacements[token] = word
        }
        return tokenRegex.replace(payload) { match -> replacements[match.value] ?: match.value }
    }
}

private const val PIPE = '|'

/** Cursor over the packed argument payload; every read leaves [index] after the token. */
private class PackedCursor(
    private val source: String,
    start: Int,
) {
    private var index = start

    fun readQuoted(): String? {
        skipWhitespace()
        if (index >= source.length) return null
        val quote = source[index]
        if (quote != '\'' && quote != '"') return null
        index++
        val out = StringBuilder()
        while (index < source.length) {
            val ch = source[index]
            if (ch == '\\') {
                index++
                if (index >= source.length) return null
                out.append(source[index])
                index++
                continue
            }
            if (ch == quote) {
                index++
                return out.toString()
            }
            out.append(ch)
            index++
        }
        return null
    }

    fun readNumber(): Int? {
        while (index < source.length && !source[index].isDigit()) {
            if (source[index] == '\'' || source[index] == '"') return null
            index++
        }
        val start = index
        while (index < source.length && source[index].isDigit()) index++
        return source.substring(start, index).toIntOrNull()
    }

    fun skipToQuote() {
        while (index < source.length && source[index] != '\'' && source[index] != '"') index++
    }

    private fun skipWhitespace() {
        while (index < source.length && source[index].isWhitespace()) index++
    }
}
