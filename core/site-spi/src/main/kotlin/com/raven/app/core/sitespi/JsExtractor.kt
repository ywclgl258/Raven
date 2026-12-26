package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers

/** UTF-16 indices are passed as-is. Rust locates the corresponding UTF-8 boundaries. */
object JsExtractor {
    fun extractBraceObject(source: String, marker: String, fromIndex: Int = 0): String? =
        extract(0, source) {
            text(marker)
            int(fromIndex)
        }

    fun extractBalanced(
        source: String,
        startIndex: Int,
        openChar: Char = '{',
        closeChar: Char = '}',
    ): String? = extract(1, source) {
        int(startIndex)
        int(openChar.code)
        int(closeChar.code)
    }

    fun extractJsStringVar(source: String, varName: String): String? =
        extract(2, source) { text(varName) }

    fun unescapeJsString(raw: String): String =
        if ('\\' in raw) extract(3, raw) ?: raw else raw

    fun extractNextRscFlightChunks(html: String): String = extract(4, html).orEmpty()

    private fun extract(mode: Int, source: String, options: RustParsers.Packet.() -> Unit = {}): String? =
        RustParsers.largeRequest(847, {
            int(mode)
            text(source)
            options()
        }) {
            // A missing match is a valid result and differs from an empty string literal.
            if (hasRemaining()) listOf(text()) else emptyList()
        }?.singleOrNull()
}
