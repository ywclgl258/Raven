package com.raven.app.feature.library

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
        val item = fav(SiteId.COSERSLOVE, "a1")
        val cached = mapOf<String, List<TagRef>>()
        val siteAuthors = mapOf("coserslove:a1" to listOf(TagRef("wrong-author", "Wrong Author", "author")))
        val override = mapOf("coserslove:a1" to listOf(TagRef("right-author", "Right Author", "author")))

        val text = favoriteSearchText(item, cached, emptyMap(), override, siteAuthors, "CosersLove")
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
            foldersByKey = mapOf("r34v:v1" to setOf("f1")), tagIndex = FavoriteTagIndex(emptyList(), emptyMap()),
            authorOverrides = emptyMap(), siteAuthors = emptyMap(),
            siteRegistry = com.raven.app.core.sitespi.SiteRegistry(emptyList()), collapsedKeys = emptySet(),
        )
        assertEquals(listOf("Later", "Empty", "未分组"), sections.map { it.title })
        assertEquals(1, sections.first { it.folderId == "f1" }.items.size)
        assertTrue(sections.first { it.title == "Empty" }.items.isEmpty())
    }
}
