package com.raven.app.core.common

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryRewriterTest {
    private val dict = TagDictionary(
        mapOf(
            "tentacles" to "触手",
            "stockings" to "丝袜",
            "blonde" to "金发",
            "big breasts" to "巨乳",
        ),
    )

    private fun request(query: String?, scope: SearchScope = SearchScope.ALL) = FeedRequest(
        siteId = SiteId.NHENTAI,
        query = query,
        scope = scope,
    )

    @Test
    fun `disabled profile never rewrites`() {
        val out = SearchQueryRewriter.candidates(request("巨乳 触手"), SearchQueryProfile(), dict)
        assertTrue(out.isEmpty())


    }

    @Test
    fun `chinese tag maps to canonical english first`() {
        val profile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
        val out = SearchQueryRewriter.candidates(request("触手"), profile, dict)
        assertTrue(out.isNotEmpty())
        assertEquals("tentacles", out.first().request.query)
        assertEquals("英文标签", out.first().label)
    }

    @Test
    fun `tag scope keeps canonical english phrase spacing for site-side tag formatting`() {
        val profile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
        val out = SearchQueryRewriter.candidates(request("巨乳", SearchScope.TAG), profile, dict)
        assertTrue(out.any { it.request.query == "big breasts" && it.label == "英文标签" })
        assertFalse(out.any { (it.request.query ?: "").contains('_') })
    }

    @Test
    fun `author scope never uses tag dictionary translation`() {
        val profile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
        val out = SearchQueryRewriter.candidates(request("触手", SearchScope.AUTHOR), profile, dict)
        assertFalse(out.any { it.request.query == "tentacles" })
    }

    @Test
    fun `traditional variant generated for zh hant backend`() {
        val profile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)
        val out = SearchQueryRewriter.candidates(request("触手"), profile, dict)
        assertEquals("觸手", out.first().request.query)
        assertEquals("繁体词", out.first().label)
        // ZH_HANT backend keeps the traditional word; English dictionary fallback is not offered
        assertTrue(out.none { it.label == "英文标签" })
    }

    @Test
    fun `simplified variant generated for zh hans backend`() {
        val profile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANS)
        val out = SearchQueryRewriter.candidates(request("觸手"), profile, dict)
        assertEquals("触手", out.first().request.query)
        assertEquals("简体词", out.first().label)
    }

    @Test
    fun `ambiguous traditional compound uses phrase override`() {
        assertEquals("頭髮", ChineseScriptNormalizer.toTraditional("头发"))
        assertEquals("後宮", ChineseScriptNormalizer.toTraditional("后宫"))
        assertEquals("裡面", ChineseScriptNormalizer.toTraditional("里面"))
        assertEquals("關係", ChineseScriptNormalizer.toTraditional("关系"))
        assertEquals("触手", ChineseScriptNormalizer.toSimplified("觸手"))
    }

    @Test
    fun `strict and backend strips bracket noise and relaxes to core term`() {
        val profile = SearchQueryProfile(enabled = true, strictAllTermsAnd = true)
        val out = SearchQueryRewriter.candidates(request("巨乳 [无修正] (C104) 触手"), profile, dict)
        assertTrue(out.any { it.request.query == "巨乳 触手" })
        assertTrue(out.any { it.label == "核心词" })
    }

    @Test
    fun `native dsl tokens survive noise stripping`() {
        val profile = SearchQueryProfile(enabled = true, strictAllTermsAnd = true)
        val dsl = "$" + "tag:asmr"
        val out = SearchQueryRewriter.candidates(request(dsl + " [C104] 中文"), profile, dict)
        assertTrue(out.any { it.request.query == dsl + " 中文" })
    }

    @Test
    fun `quoted phrases are protected from noise stripping`() {
        val profile = SearchQueryProfile(enabled = true, strictAllTermsAnd = true)
        val out = SearchQueryRewriter.candidates(request("\"big breasts\" [无修正] stuff"), profile, dict)
        assertTrue(out.any { it.label == "精简检索词" && it.request.query == "\"big breasts\" stuff" })
    }

    @Test
    fun `candidates are deduplicated and never equal the original query`() {
        val profile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT, strictAllTermsAnd = true)
        val original = request("触手")
        val out = SearchQueryRewriter.candidates(original, profile, dict)
        val queries = out.map { it.request.query }
        assertTrue(queries.none { it == original.query })
        assertEquals(queries.size, queries.distinct().size)
    }

    @Test
    fun `core term never splits a protected quoted phrase`() {
        val profile = SearchQueryProfile(enabled = true, strictAllTermsAnd = true)
        val out = SearchQueryRewriter.candidates(request("\"big breasts\" 触手"), profile, dict)
        assertFalse(out.any { it.label == "核心词" && (it.request.query ?: "").contains("\"") })
    }

    @Test
    fun `multi token dictionary translation and synonym expansion produce candidates`() {
        val profile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)
        val multi = SearchQueryRewriter.candidates(request("触手 丝袜"), profile, dict)
        assertTrue(multi.any { it.request.query == "tentacles stockings" && it.label == "英文标签" })

        val mixed = SearchQueryRewriter.candidates(request("触手 unknownword"), profile, dict)
        assertTrue(mixed.any { it.request.query == "tentacles unknownword" && it.label == "英文标签" })

        val withSynonyms = TagDictionary(
            mapOf("tentacles" to "触手"),
        )
        val syn = SearchQueryRewriter.candidates(request("tentacle"), profile, withSynonyms)
        assertTrue(syn.any { it.request.query == "tentacles" && it.label == "标签规范词" })
    }

}
