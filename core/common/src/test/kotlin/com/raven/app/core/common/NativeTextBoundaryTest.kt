package com.raven.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeTextBoundaryTest {
    @Test
    fun preservesUtf16PositionsAcrossPacketBoundaries() {
        val prefix = "測".repeat(524_286)
        val chunk = prefix + "1:02:03🐦"
        val text = chunk.repeat(2)
        assertEquals(listOf(prefix.length, chunk.length + prefix.length), TimestampParser.parseSpans(text).map { it.start })
        assertEquals(ChineseScriptNormalizer.toSimplified("測").repeat(prefix.length).let { (it + "1:02:03🐦").repeat(2) },
            ChineseScriptNormalizer.toSimplified(text))
    }

    @Test
    fun customShareLimitPreservesLinksAcrossWindowsAndDeduplicates() {
        val link = "https://example.org/path"
        val other = "https://example.org/end"
        val chunk = "测".repeat(524_278) + "🐦 $link "
        val raw = chunk.repeat(2) + other
        assertEquals(listOf(link, other), UrlSanitizer.extractUrlsFromText(raw, raw.length))
    }

    @Test
    fun unpairedSurrogatesDoNotCrashSharedTextReaders() {
        val raw = "🐦\uD800 1:01 https://example.org/"
        assertEquals(4, TimestampParser.parseSpans(raw).single().start)
        assertEquals(listOf("https://example.org/"), UrlSanitizer.extractUrlsFromText(raw))
        assertEquals(raw, ChineseScriptNormalizer.toTraditional(raw))
    }
}
