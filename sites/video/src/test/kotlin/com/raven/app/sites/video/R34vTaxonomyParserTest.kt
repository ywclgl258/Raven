package com.raven.app.sites.video

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class R34vTaxonomyParserTest {
    @Test
    fun parsesGroupedTaxonomySectionsWithDedupAndBlankLabelFallback() {
        val doc = Jsoup.parse(
            """
            <div>
              <div class="vp-group__title">Characters</div>
              <a href="/characters/hero-one/">Hero One</a>
              <a href="/characters/hero-one/">Hero Duplicate</a>
              <div class="vp-group__title">Categories</div>
              <div><a href="/categories/3d/">3D</a></div>
              <div class="vp-group__title">Channel</div>
              <a href="/channels/studio-ch/">Studio Ch</a>
              <div class="vp-group__title">Artists</div>
              <a href="/models/alice-art/">Alice</a>
              <div class="vp-group__title">Tags</div>
              <a href="/tags/sci-fi-theme/"></a>
              <div class="vp-group__title">Unknown</div>
              <a href="/tags/ignored/">Ignored</a>
            </div>
            """.trimIndent(),
        )
        val parsed = R34vTaxonomyParser.parseDetailTaxonomy(doc, "https://rule34video.com")
        assertEquals(listOf("hero-one"), parsed.characters.map { it.slug })
        assertEquals("character", parsed.characters.single().namespace)
        assertTrue(parsed.characters.single().url.contains("/tags/hero-one/"))
        assertEquals(listOf("category", "channel"), parsed.categories.map { it.namespace })
        assertEquals(listOf("alice-art"), parsed.authors.map { it.id })
        assertEquals(listOf("sci fi theme"), parsed.tags.map { it.label })
    }

    @Test
    fun parsesFallbackSuggestTaxonomyAndComments() {
        val doc = Jsoup.parse(
            """
            <div data-suggest-type="tag"><a href="/tags/mecha/?x=1">Mecha</a></div>
            <div data-suggest-type="category"><a href="/categories/short/#top">Short</a></div>
            <div data-suggest-type="model"><a href="/models/bob/">Bob</a></div>
            <div id="tab_comments">
              <div class="comment_item" data-comment-id="c42">
                <a href="/members/alice">Alice</a>
                <div class="comment_text">Great render</div>
                <span class="comment_date">2 days ago</span>
                <span class="comment_likes">12</span>
                <img class="avatar" src="/avatars/a.png" />
              </div>
              <div class="comment-item">
                <span class="author">NoBody</span>
              </div>
              <div class="comment">
                <span class="author">Caro</span>
                <div class="message">Nice!</div>
              </div>
            </div>
            """.trimIndent(),
        )
        val taxonomy = R34vTaxonomyParser.parseDetailTaxonomy(doc, "https://rule34video.com")
        assertEquals(listOf("mecha"), taxonomy.tags.map { it.slug })
        assertEquals(listOf("short"), taxonomy.categories.map { it.slug })
        assertEquals(listOf("bob"), taxonomy.authors.map { it.id })

        val comments = R34vTaxonomyParser.parseDetailComments(doc, "https://rule34video.com")
        assertEquals(2, comments.size)
        assertEquals("c42", comments[0].id)
        assertEquals("Alice", comments[0].author)
        assertEquals(12, comments[0].likes)
        assertEquals("Caro", comments[1].author)
    }
}
