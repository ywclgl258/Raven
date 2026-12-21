package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PublicVideoDirectoryTest {
    @Test
    fun nativeCardsKeepHostValidationAndMirrorImages() {
        val base = PornhubSitePlugin.BASE_URL
        val categories = PublicVideoDirectory.Pornhub.parse(
            """
            <li><img data-thumb_url="/cat.jpg"><a href="/categories/animation/">Animation</a><var>3.5K</var></li>
            <li><a href="https://foreign.example/categories/other/">Other</a></li>
            <li><a href="/categories/animation/more">Nested</a></li>
            """,
            "$base/categories", SearchScope.ALL, "/categories/", "分类",
        )
        val mirror = "https://example.org"
        val genres = PublicVideoDirectory.Missav.parse(
            """
            <li><img data-src="/genre.jpg"><a href="/genres/cat%20one?sort=recent"><span>One</span></a><p>12 部</p></li>
            <a href="/genres/ranking">Ranking</a>
            """,
            mirror, SearchScope.TAG, "/genres/",
        )
        if (!RustParsers.available) {
            assertNull(categories)
            assertNull(genres)
            return
        }
        assertEquals(
            DirectoryEntry(
                SiteId.PORNHUB, "animation", "Animation", "$base/categories/animation/",
                SearchScope.ALL, "分类", "$base/cat.jpg", 3500,
            ),
            checkNotNull(categories).single(),
        )
        assertEquals(
            DirectoryEntry(
                SiteId.MISSAV, "cat one", "One", "${MissavSitePlugin.BASE_URL}/genres/cat%20one",
                SearchScope.TAG, "", "$mirror/genre.jpg", 12,
            ),
            checkNotNull(genres).single(),
        )
        assertNull(PublicVideoDirectory.Pornhub.parse("<base href='/'>", base, SearchScope.ALL, "/categories/"))
    }

    @Test
    fun nativeDirectoriesMatchExpectedScopeFallbacksAndRankingTypes() {
        val base = R34vSitePlugin.BASE_URL
        val tags = PublicVideoDirectory.R34v.parse(
            """<div class="thumbs"><a href="/tags/test/" title="Test"><img data-rd-src="/tag.jpg"></a></div>
               <a href="/tags/ignored">Outside</a>""",
            base, SearchScope.TAG, "/tags/",
        )
        val works = PublicVideoDirectory.R34vWorks.parse(
            """<a href="/top-characters/all">All 12</a><a href="/top-characters/show">Show</a>""",
            base, SearchScope.CHARACTER,
        )
        val artists = PublicVideoDirectory.R34vRanking.parse(
            """<div><header><h2 class="title">Top Artists</h2></header><section class="aside_wrap">
               <a class="item" href="/models/author/"><b class="name">Artist</b><span class="rating">5</span></a>
               </section></div>""",
            base, SearchScope.CHARACTER,
        )
        val characters = PublicVideoDirectory.R34vRanking.parse(
            """<li class="cs-row"><a href="/characters/cat/">Cat</a><span class="cs-row__v">28 videos</span></li>""",
            base, SearchScope.CHARACTER,
        )
        if (!RustParsers.available) {
            listOf(tags, works, artists, characters).forEach { assertNull(it) }
            return
        }
        assertEquals(
            DirectoryEntry(SiteId.R34V, "test", "Test", "$base/tags/test/", SearchScope.TAG, coverUrl = "$base/tag.jpg"),
            checkNotNull(tags).single(),
        )
        assertEquals(
            DirectoryEntry(SiteId.R34V, "show", "Show", "$base/top-characters/show", SearchScope.CHARACTER),
            checkNotNull(works).single(),
        )
        assertEquals(
            DirectoryEntry(SiteId.R34V, "author", "Artist", "$base/models/author/", SearchScope.AUTHOR, "5"),
            checkNotNull(artists).single(),
        )
        assertEquals(
            DirectoryEntry(SiteId.R34V, "cat", "Cat", "$base/characters/cat/", SearchScope.CHARACTER, "28 videos", itemCount = 28),
            checkNotNull(characters).single(),
        )
    }
}
