package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExploreRecommendationRankingTest {
    private val site = SiteId("first")
    private val other = SiteId("second")
    private val like = LikedMedia(site, "1", MediaKind.VIDEO, "Liked", "", authorName = "Artist")

    @Test
    fun `cold start uses distinct feed order up to the card limit without claiming matches`() {
        val feed = (1..34).map { sampleMediaItem(site, it.toString()) }
        val cards = rank(emptyList(), listOf(feed.first()) + feed)

        assertEquals(feed.take(30), cards.map { it.item })
        if (RustParsers.available) {
            val cold = requireNotNull(nativeSupplement(emptyList(), listOf(feed.first()) + feed, emptyList(), 30))
            assertEquals(cards.map { it.item to it.reason }, cold)
            assertEquals(emptyList<Any>(), nativeSupplement(emptyList(), feed, emptyList(), 0))
        }
        assertTrue(cards.all { it.matchedTags.isEmpty() && it.reason.contains("公开") })
        assertTrue(rank(emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun `tagless likes prefer the author then same site and kind without repeating liked works`() {
        val likedItem = sampleMediaItem(site, like.mediaId)
        val sameSite = sampleMediaItem(site, "2", MediaKind.COMIC)
        val sameKind = sampleMediaItem(other, like.mediaId) // Same raw id, different work.
        val general = sampleMediaItem(other, "3", MediaKind.AUDIO)
        val author = general.copy(id = "4", author = AuthorRef("artist", "Artist"))
        val cards = rank(listOf(like), listOf(general, sameKind, likedItem, sameSite, author, author, sameSite))

        assertEquals(listOf(author, sameSite, sameKind, general), cards.map { it.item })
        assertTrue(cards.all { it.matchedTags.isEmpty() })
        assertTrue(cards[0].reason.contains("Artist"))
        assertTrue(cards[1].reason.contains("同一站点"))
        assertTrue(cards[2].reason.contains("类型相同"))
        assertTrue(cards[3].reason.contains("公开"))
        if (RustParsers.available) {
            val native = nativeSupplement(listOf(like), listOf(general, likedItem, sameKind, author, sameSite), cards.take(1), 3)
            assertEquals(cards.drop(1).map { it.item to it.reason }, native)
        }
        assertTrue(rank(listOf(like), listOf(likedItem)).isEmpty())
    }

    @Test
    fun `reducing a feed tag changes match order but cached tag hits still outrank supplements`() {
        val sky = TagRef("sky")
        val sea = TagRef("sea")
        val likes = listOf(like.copy(tags = listOf(sky, sea)))
        val plain = sampleMediaItem(site, "2")
        val tagged = sampleMediaItem(other, "3", tags = listOf(sky))
        val cached = sampleMediaItem(other, "4")
        val feed = listOf(plain, tagged, cached)
        val cache = mapOf(cached.compositeKey to listOf(sea))

        assertEquals(listOf(tagged, cached, plain), rank(likes, feed, cache).map { it.item })
        val reduced = rank(likes, feed, cache, mapOf("sky" to LibraryTagPreference.REDUCED))
        assertEquals(listOf(cached, tagged, plain), reduced.map { it.item })
        assertEquals(listOf(listOf("海"), listOf("天"), emptyList()), reduced.map { it.matchedTags })
    }

    @Test
    fun `supplements keep same-id photos distinct from matching videos`() {
        val match = sampleMediaItem(site, "2").copy(author = AuthorRef("artist", "Artist"))
        val photo = sampleMediaItem(site, "2", MediaKind.PHOTO)
        val feed = listOf(match, photo, match, photo)
        assertEquals(listOf(match, photo), rank(listOf(like), feed).map { it.item })
    }

    @Test
    fun `matched tags strip hashtags and normalize traditional labels`() {
        val raw = TagRef(slug = "inner", label = "#內射")
        val creator = TagRef(slug = "artist", label = "星愛", namespace = "author")
        val likes = listOf(like.copy(tags = listOf(raw, creator)))
        val candidate = sampleMediaItem(other, "3", tags = listOf(raw, creator))
        val cards = rank(likes, listOf(candidate))

        assertEquals(setOf("内射", "星愛"), cards.single().matchedTags.toSet())
        assertTrue(cards.single().reason.contains("内射"))
        assertTrue(cards.single().reason.contains("星愛"))
    }

    private fun rank(
        likes: List<LikedMedia>,
        candidates: List<MediaItem>,
        cache: Map<String, List<TagRef>> = emptyMap(),
        adjustments: Map<String, LibraryTagPreference> = emptyMap(),
    ) = rankRecommendationCards(
        likes = likes,
        weights = adjustedLibraryTagWeights(LikeRecommendationEngine.computeTagWeights(likes, nowMs = 0L), adjustments),
        candidates = candidates,
        cachedTagsByKey = cache,
        translateTags = true,
        dictionary = TagDictionary(mapOf("sky" to "天", "sea" to "海")),
        siteLabel = { it.value },
    )
}
