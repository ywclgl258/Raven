package com.raven.app.core.common

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkTagSnapshotTest {
    @Test
    fun `encode and decode round trip normalized tags and authors`() {
        val tags = listOf(
            TagRef("glasses", "Glasses", "tag", url = "https://example.test/tag/glasses", count = 12),
            TagRef("glasses", "Glasses", "tag"),
            TagRef("", "", ""),
        )
        val authors = WorkTagSnapshot.authorTags(listOf(AuthorRef("artist-1", "Snapshot Author")), AuthorRef("artist-1", "Snapshot Author"))

        val extra = WorkTagSnapshot.merge(mapOf("custom" to "keep"), tags = tags, authors = authors)

        assertEquals("keep", extra["custom"])
        assertEquals(listOf(TagRef("glasses", "Glasses", "tag")), WorkTagSnapshot.tagsFromExtra(extra))
        assertEquals(listOf(TagRef("artist-1", "Snapshot Author", "author")), WorkTagSnapshot.authorsFromExtra(extra))
        assertEquals(
            2,
            WorkTagSnapshot.distinctByIdentity(
                listOf(TagRef("alice", "Alice", "character"), TagRef("alice", "Alice", "tag")),
            ).size,
        )
    }

    @Test
    fun `merge keeps unrelated extras and ignores blank snapshots`() {
        val extra = WorkTagSnapshot.merge(mapOf("badge" to "HD"), tags = emptyList(), authors = emptyList())

        assertEquals(mapOf("badge" to "HD"), extra)
        assertFalse(WorkTagSnapshot.EXTRA_TAGS in extra)
        assertFalse(WorkTagSnapshot.EXTRA_AUTHORS in extra)
    }

    @Test
    fun `malformed snapshot decodes to empty list`() {
        assertTrue(WorkTagSnapshot.decode("{not json").isEmpty())
        assertTrue(WorkTagSnapshot.decode("  ").isEmpty())
        assertTrue(WorkTagSnapshot.decode(null).isEmpty())
    }
}
