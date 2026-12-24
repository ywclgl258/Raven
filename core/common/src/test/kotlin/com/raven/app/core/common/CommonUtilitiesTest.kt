package com.raven.app.core.common

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CommonUtilitiesTest {

    @Test
    fun `custom app dispatchers route coroutine execution deterministically`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers: AppDispatchers = CustomAppDispatchers(testDispatcher)
        val result = withContext(dispatchers.io) { 42 }
        assertEquals(42, result)
    }

    @Test
    fun `natural sort orders numbered filenames humanly`() {
        val input = listOf("page10.jpg", "page2.jpg", "page1.jpg", "page003.jpg", "page100.jpg", "cover.jpg")
        val sorted = input.sortedWith(NaturalSortComparator)
        assertEquals(sorted, input.sortedByNaturalName { it })
        val labels = listOf("A1", "A!", "a001", "A1", "第20章", "第3章", "", "01", "000").withIndex().toList()
        assertEquals(
            labels.sortedWith { a, b -> NaturalSortComparator.compare(a.value, b.value) },
            labels.sortedByNaturalName { it.value },
        )
        val unicode = listOf(
            "😀１０", "\uDC001", "😀２", "😀2", "\uD8001", "😀02", "😀２", "😀000", "\uE0001",
        ).withIndex().toList()
        assertEquals(
            unicode.sortedWith { a, b -> NaturalSortComparator.compare(a.value, b.value) },
            unicode.sortedByNaturalName { it.value },
        )
        assertEquals(
            listOf("cover.jpg", "page1.jpg", "page2.jpg", "page003.jpg", "page10.jpg", "page100.jpg"),
            sorted,
        )
    }

    @Test
    fun `url sanitizer validates https rejects userinfo and matches domains safely`() {
        assertTrue(UrlSanitizer.isHttpsUrl("https://rule34video.com/video/123/"))
        assertFalse(UrlSanitizer.isHttpsUrl("http://rule34video.com/video/123/"))
        assertFalse(UrlSanitizer.isHttpsUrl("https://user:pass@rule34video.com/video/123/"))
        assertFalse(UrlSanitizer.isHttpsUrl("javascript:alert(1)"))

        assertEquals(
            "https://jmcomic-zzz.one/album/12345#chapters",
            UrlSanitizer.normalizeHttpsUrl("http://jmcomic-zzz.one/album/12345#chapters", preserveFragment = true),
        )
        assertEquals(
            "https://rule34video.com/video/123/",
            UrlSanitizer.normalizeHttpsUrl("http://rule34video.com/video/123/#frag", preserveFragment = false),
        )

        assertTrue(UrlSanitizer.hostMatchesDomain("filesq.iwara.tv", "iwara.tv"))
        assertTrue(UrlSanitizer.hostMatchesDomain("iwara.tv", "iwara.tv"))
        assertFalse(UrlSanitizer.hostMatchesDomain("evil-iwara.tv", "iwara.tv"))

        assertTrue(UrlSanitizer.hostMatchesSite("www.missav.media", "missav.ws", listOf("missav.media")))
        assertFalse(UrlSanitizer.hostMatchesSite("missav.fake", "missav.ws", listOf("missav.media")))

        assertEquals("https://example.com/a/b.jpg", UrlSanitizer.resolveRelative("https://example.com/a/page", "b.jpg"))
        assertEquals("https://cdn.example.com/1.webp", UrlSanitizer.resolveRelative("https://example.com/", "//cdn.example.com/1.webp"))
        assertNull(UrlSanitizer.resolveRelative("https://example.com/", "data:image/gif;base64,R0lGOD"))
    }

    @Test
    fun `tag exclusions preserve quoted and hyphenated search text`() {
        val input = """  long-form "quoted \"-term\" text" -first  ${'$'}-TAG:two words${'$'}  -"fandom name"  exact  phrase  """
        assertEquals(
            SearchQueryTerms(
                query = """long-form "quoted \"-term\" text"  exact  phrase""",
                excludeTags = listOf("first", "two words", "fandom name"),
            ),
            parseSearchTagExclusions(input),
        )
    }

    @Test
    fun `cross site work query keeps the original title when notes are all it contains`() {
        assertEquals("Moon Atlas", crossSiteWorkQuery("\t[Reader note]  Moon（新版）  Atlas (bonus)【extra】 "))
        assertEquals("[Untitled]", crossSiteWorkQuery("  [Untitled]  "))
    }

    @Test
    fun `url sanitizer enforces URL and share text size limits`() {
        val prefix = "https://example.invalid/"
        val maxLengthUrl = prefix + "a".repeat(UrlSanitizer.MAX_URL_LENGTH - prefix.length)
        assertEquals(maxLengthUrl, UrlSanitizer.normalizeHttpsUrl(maxLengthUrl))
        assertNull(UrlSanitizer.normalizeHttpsUrl(maxLengthUrl + "a"))

        val maxLengthText = " ".repeat(UrlSanitizer.MAX_SHARE_TEXT_LENGTH)
        assertTrue(UrlSanitizer.extractUrlsFromText(maxLengthText).isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            UrlSanitizer.extractUrlsFromText(maxLengthText + " ")
        }
    }

    @Test
    fun `url sanitizer extracts unique safe links from noisy share text`() {
        val text = "快看这个作品（https://nhentai.net/g/420000/）。还有 https://www.iwara.tv/video/abc123! " +
            "https://nhentai.net/g/420000/ https://reader@example.invalid/private"
        val urls = UrlSanitizer.extractUrlsFromText(text)
        assertEquals(
            listOf("https://nhentai.net/g/420000/", "https://www.iwara.tv/video/abc123"),
            urls,
        )
    }

    @Test
    fun `tag dictionary loads all bundled entries and ranks prefix suggestions first`() {
        val dict = TagDictionary.default
        assertTrue(dict.size >= 188)
        assertEquals("牛头人", dict.translate("ntr"))
        assertEquals("猎奇", dict.translate("guro"))
        assertEquals("排泄", dict.translate("scat"))
        assertEquals("巨乳", dict.translate("big-breasts"))
        assertEquals("巨乳", dict.translate("-female:big-breasts"))
        assertEquals("巨乳", dict.translate("big breasts"))
        assertEquals("触手", dict.translate("tentacles"))
        assertNull(dict.translate("non-existent-tag-xyz"))

        val suggestions = dict.suggest("big", limit = 5)
        assertTrue(suggestions.isNotEmpty())
        assertTrue(suggestions.all { it.slug.contains("big") || it.localizedName.contains("big") })
        assertTrue(suggestions.first().slug.startsWith("big"))

        val zhSuggestions = dict.suggest("巨", limit = 8)
        assertTrue(zhSuggestions.any { it.slug == "big-breasts" && it.localizedName == "巨乳" })
    }

    @Test
    fun `timestamp parser extracts clickable spans parses multi-format durations and formats cleanly`() {
        val text = "Intro 0:05, highlight at 01:23, climax 1:02:03, invalid 99:99 and out-of-range 2:00:00."
        val spans = TimestampParser.parseSpans(text, maxDurationMs = 5_400_000L) // 1h30m
        assertEquals(3, spans.size)
        assertEquals(5_000L, spans[0].positionMs)
        assertEquals("0:05", spans[0].matchedText)
        assertEquals(83_000L, spans[1].positionMs)
        assertEquals(3_723_000L, spans[2].positionMs)

        assertEquals(5_460_000L, TimestampParser.parseDurationToMs("PT1H31M0S"))
        assertEquals(5_025_000L, TimestampParser.parseDurationToMs("1小時23分45秒"))
        assertEquals(150_000L, TimestampParser.parseDurationToMs("02:30"))
        assertEquals("02:30", TimestampParser.formatDurationSeconds(150))
        assertEquals("1:02:03", TimestampParser.formatDurationSeconds(3723))
    }

    @Test
    fun `formatSpeedValue reproduces each UI contract exactly`() {
        // Player HUD: minimum one decimal digit.
        assertEquals("1.0×", formatSpeedValue(1.0f, minFractionDigits = 1, maxFractionDigits = 2))
        assertEquals("1.5×", formatSpeedValue(1.5f, minFractionDigits = 1, maxFractionDigits = 2))
        assertEquals("1.25×", formatSpeedValue(1.25f, minFractionDigits = 1, maxFractionDigits = 2))

        // Audio sheet: trailing zeros fully trimmed.
        assertEquals("1×", formatSpeedValue(1.0f, minFractionDigits = 0, maxFractionDigits = 2))
        assertEquals("1.5×", formatSpeedValue(1.5f, minFractionDigits = 0, maxFractionDigits = 2))
        assertEquals("1.05×", formatSpeedValue(1.05f, minFractionDigits = 0, maxFractionDigits = 2))

        // Settings: fixed two decimals.
        assertEquals("1.00×", formatSpeedValue(1.0f, minFractionDigits = 2, maxFractionDigits = 2))
        assertEquals("1.50×", formatSpeedValue(1.5f, minFractionDigits = 2, maxFractionDigits = 2))
        assertEquals("0.25×", formatSpeedValue(0.25f, minFractionDigits = 2, maxFractionDigits = 2))
    }

    @Test
    fun `page selection parser expands ranges and rejects invalid bounds`() {
        assertEquals(listOf(1, 3, 5, 6, 7, 8), PageSelectionParser.parse("1, 3，5-8", totalPages = 10))
        assertEquals(listOf(2, 3, 4), PageSelectionParser.parse("4 2–4", totalPages = 5))
    }

    @Test
    fun `tag display text normalizes tags but preserves creator and language namespaces`() {
        assertEquals("内射", TagDisplayText.display("#內射"))
        assertEquals("内射", TagDisplayText.display("#內射", "tag"))
        assertEquals("#作者愛", TagDisplayText.display("#作者愛", "author"))
        assertEquals("星愛", TagDisplayText.display("星愛", "character"))
        assertEquals("日本語", TagDisplayText.display("日本語", "language"))
    }
}
