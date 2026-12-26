package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers

/** Decodes Dean Edwards Packer dictionaries without executing script. */
object Base62Packer {
    /** Malformed and unpacked inputs retain the original String instance. */
    fun unpack(source: String): String = extract(0) { text(source) }.singleOrNull() ?: source

    fun unpackAll(html: String): List<String> = extract(1) { text(html) }

    fun encodeBaseToken(value: Int, base: Int): String? = extract(2) {
        int(value)
        int(base)
    }.singleOrNull()

    private fun extract(mode: Int, write: RustParsers.Packet.() -> Unit): List<String> =
        RustParsers.largeRequest(848, {
            int(mode)
            write()
        }) {
            buildList { while (hasRemaining()) add(text()) }
        }.orEmpty()
}
