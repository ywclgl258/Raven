package com.raven.app.core.sitespi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SiteExtractorBoundaryTest {
    @Test
    fun jsUsesUtf16IndicesAndHonorsTheExactDelimiter() {
        val source = "😀x={} x={a:`}`,b:'}',n:{}}"
        assertEquals("{a:`}`,b:'}',n:{}}", JsExtractor.extractBraceObject(source, "x", 4))
        assertEquals("{}", JsExtractor.extractBraceObject(source, "x", -1))
        assertEquals("{}", JsExtractor.extractBalanced(source, 4))
        assertNull(JsExtractor.extractBalanced(source, 1))
        assertNull(JsExtractor.extractBalanced(source, 3))
        assertNull(JsExtractor.extractBalanced("{unclosed", 0))
        assertEquals("《'》'《》》", JsExtractor.extractBalanced("😀《'》'《》》x", 2, '《', '》'))
    }

    @Test
    fun jsMatchesLiteralVariableNamesAndDistinguishesMissingAndEmptyStrings() {
        assertEquals("A'B", JsExtractor.extractJsStringVar("""a0b="x"; xa.b='z'; a.b = 'A\'B'""", "a.b"))
        assertEquals("", JsExtractor.extractJsStringVar("let item = ''", "item"))
        assertNull(JsExtractor.extractJsStringVar("item2='no'; item='unclosed", "item"))
        assertEquals("😀\\xZZ\\u12", JsExtractor.unescapeJsString("""\uD83D\uDE00\xZZ\u12"""))
        val large = "x".repeat(2 shl 20)
        assertEquals("done", JsExtractor.extractNextRscFlightChunks("""${large}self.__next_f.push([1,"done"])"""))
    }

    @Test
    fun packerPreservesMalformedInputsAndDictionaryHoles() {
        val raw = """eval(function(p,a,c,k,e,d){return p}('0 1 10 11 00 x_0',2,4,'1|A||x'.split('|')))"""
        val bad = raw.replace(",2,4", ",2,5")
        assertSame(bad, Base62Packer.unpack(bad))
        assertEquals(listOf("1 A 10 x 00 x_0", "1 A 10 x 00 x_0"), Base62Packer.unpackAll(raw + bad + raw))
        assertNull(Base62Packer.encodeBaseToken(-1, 10))
        assertNull(Base62Packer.encodeBaseToken(2, 63))
        assertEquals("0", Base62Packer.encodeBaseToken(0, 2))
        assertEquals("1".repeat(31), Base62Packer.encodeBaseToken(Int.MAX_VALUE, 2))
    }

    @Test
    fun htmlKeepsTheOriginalEntityPassOrderAndUrlComponentRules() {
        assertEquals("😀&#x41;&unknown;&#1114112;", HtmlUrlCleaner.decodeBasicHtmlEntities("&#128512;&amp;#x41;&unknown;&#1114112;"))
        assertEquals("AbC.JpG?i=.jpg.jpg", HtmlUrlCleaner.deduplicateImageExtension("AbC.JpG.jpg.JPG?i=.jpg.jpg"))
        assertEquals("A+%2B%7E*%E4%B8%AD", HtmlUrlCleaner.encodeQueryParam("A +~*中"))
        assertEquals("A%20%2B%7E*%E4%B8%AD", HtmlUrlCleaner.encodePathSegment("A +~*中"))
        assertEquals("x+/%", HtmlUrlCleaner.decodePathSegment("x+%2F%25"))
        assertEquals("x /%", HtmlUrlCleaner.decodeUrlComponent("x+%2F%25"))
        assertEquals("x+%41%ZZ", HtmlUrlCleaner.decodeUrlComponent("x+%41%ZZ"))
        assertEquals(listOf("a b", "a+b"), HtmlUrlCleaner.decodePathSegments("/a+b/a%2Bb", plusAsSpace = true))
    }
}
