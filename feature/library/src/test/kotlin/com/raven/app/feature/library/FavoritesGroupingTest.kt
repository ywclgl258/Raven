package com.raven.app.feature.library

import com.raven.app.core.common.WorkTagSnapshot
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesGroupingTest {

    private fun fav(site: SiteId, id: String) = FavoriteItem(
        siteId = site, targetId = id, kind = FavoriteKind.PHOTO,
        title = "Work $id", url = "https://example/$id", addedAt = 1L,
    )

    @Test
    fun authorOverrideSupersedesSiteAuthorInGroupingAndSearchText() {
        val item = fav(SiteId.FOURKHD, "a1")
        val cached = mapOf<String, List<TagRef>>()
        val siteAuthors = mapOf("4khd:a1" to listOf(TagRef("wrong-author", "Wrong Author", "author")))
        val override = mapOf("4khd:a1" to listOf(TagRef("right-author", "Right Author", "author")))

        val text = favoriteSearchText(item, cached, emptyMap(), override, siteAuthors, "4KHD")
        assertTrue(text.contains("right author"))
        assertTrue(!text.contains("wrong author"))

        val sections = buildFavoriteSections(
            items = listOf(item), groupMode = FavoriteGroupMode.AUTHOR, folders = emptyList(),
            foldersByKey = emptyMap(), tagIndex = buildFavoriteTagIndex(listOf(item), cached, emptyMap(), siteAuthors, override),
            authorOverrides = override, siteAuthors = siteAuthors,
            siteRegistry = com.raven.app.core.sitespi.SiteRegistry(emptyList()), collapsedKeys = emptySet(),
        )
        assertEquals(listOf("Right Author"), sections.map { it.title })
    }

    @Test
    fun folderSectionsIncludeEmptyFoldersAndUngroupedBucket() {
        val a = fav(SiteId.R34V, "v1")
        val b = fav(SiteId.NHENTAI, "c1")
        val folders = listOf(
            FavoriteFolderSummary("f1", "Later", 0, 1),
            FavoriteFolderSummary("f2", "Empty", 1, 0),
        )
        val sections = buildFavoriteSections(
            items = listOf(a, b), groupMode = FavoriteGroupMode.FOLDER, folders = folders,
            foldersByKey = mapOf("r34v:PHOTO:v1" to setOf("f1")), tagIndex = FavoriteTagIndex(emptyList(), emptyMap()),
            authorOverrides = emptyMap(), siteAuthors = emptyMap(),
            siteRegistry = com.raven.app.core.sitespi.SiteRegistry(emptyList()), collapsedKeys = emptySet(),
        )
        assertEquals(listOf("Later", "Empty", "未分组"), sections.map { it.title })
        assertEquals(1, sections.first { it.folderId == "f1" }.items.size)
        assertTrue(sections.first { it.title == "Empty" }.items.isEmpty())
    }

    @Test
    fun favoriteSearchIncludesUrlAndSnapshotFallbackSurvivesEmptyCache() {
        val item = FavoriteItem(
            siteId = SiteId.R34V,
            targetId = "v2",
            kind = FavoriteKind.VIDEO,
            title = "Snapshot Work",
            url = "https://rule34video.com/videos/77777",
            addedAt = 1L,
            extra = WorkTagSnapshot.merge(
                tags = listOf(TagRef("glasses", "Glasses", "tag")),
                authors = WorkTagSnapshot.authorTags(listOf(AuthorRef("artist-1", "Snapshot Author"))),
            ),
        )
        val text = favoriteSearchText(item, emptyMap(), emptyMap(), emptyMap(), emptyMap(), "Rule34Video")
        assertTrue(text.contains("https://rule34video.com/videos/77777"))
        assertTrue(text.contains("glasses"))
        assertTrue(text.contains("snapshot author"))

        val tagIndex = buildFavoriteTagIndex(listOf(item), emptyMap(), emptyMap(), emptyMap(), emptyMap())
        assertEquals(listOf("tag:glasses"), tagIndex.options.map { it.key })
        val sections = buildFavoriteSections(
            items = listOf(item), groupMode = FavoriteGroupMode.AUTHOR, folders = emptyList(),
            foldersByKey = emptyMap(), tagIndex = tagIndex, authorOverrides = emptyMap(),
            siteAuthors = emptyMap(), siteRegistry = com.raven.app.core.sitespi.SiteRegistry(emptyList()),
            collapsedKeys = emptySet(),
        )
        assertEquals(listOf("Snapshot Author"), sections.map { it.title })
    }

    @Test
    fun cachedAndOverriddenTagsTakePriorityOverSnapshot() {
        val item = fav(SiteId.R34V, "v3").copy(
            extra = WorkTagSnapshot.merge(tags = listOf(TagRef("snapshot", "Snapshot", "tag"))),
        )
        val key = favoriteKey(item)
        val cached = mapOf(key to listOf(TagRef("cached", "Cached", "tag")))
        val overridden = mapOf(key to listOf(TagRef("override", "Override", "tag")))
        assertEquals(listOf("cached"), effectiveTags(item, cached, emptyMap(), emptyMap(), emptyMap()).map { it.slug })
        assertEquals(listOf("override"), effectiveTags(item, cached, overridden, emptyMap(), emptyMap()).map { it.slug })
        assertEquals(listOf("snapshot"), effectiveTags(item, emptyMap(), emptyMap(), emptyMap(), emptyMap()).map { it.slug })
    }

    @Test
    fun folderKeyIncludesKindSoFoldersDoNotCollide() {
        val photo = fav(SiteId.R34V, "same")
        val video = photo.copy(kind = FavoriteKind.VIDEO)
        assertTrue(photo.compositeKey != video.compositeKey)
        assertEquals("r34v:PHOTO:same", photo.compositeKey)
        assertEquals("r34v:same", favoriteKey(photo))
    }
}
