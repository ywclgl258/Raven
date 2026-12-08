package com.raven.app.sites.novel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests for CopyManga volume grouping and deep-link book-path parsing. */
class CopynovelModelsTest {

    @Test
    fun `parseBookPath understands book volume entry and open-last routes`() {
        assertEquals(
            CopynovelModels.ParsedBookTarget("overlord"),
            CopynovelModels.parseBookPath("/book/overlord"),
        )
        assertEquals(
            CopynovelModels.ParsedBookTarget("overlord", "7", entryIndex = 0),
            CopynovelModels.parseBookPath("/book/overlord/volume/7-e0"),
        )
        assertEquals(
            CopynovelModels.ParsedBookTarget("overlord", "7", entryIndex = null, openLast = true),
            CopynovelModels.parseBookPath("/book/overlord/volume/7-last"),
        )
        assertEquals(
            CopynovelModels.ParsedBookTarget("overlord", "7"),
            CopynovelModels.parseBookPath("/book/overlord/volume/7"),
        )
        assertEquals(
            CopynovelModels.ParsedBookTarget("中"),
            CopynovelModels.parseBookPath("/book/%E4%B8%AD"),
        )
    }

    @Test
    fun `parseBookPath rejects foreign or incomplete paths`() {
        assertNull(CopynovelModels.parseBookPath(null))
        assertNull(CopynovelModels.parseBookPath("/comic/overlord"))
        assertNull(CopynovelModels.parseBookPath("/book"))
        assertNull(CopynovelModels.parseBookPath("/book/overlord/volumes/7"))
        assertNull(CopynovelModels.parseBookPath("/book//volume/7"))
    }

    @Test
    fun `groupVolumeEntries merges consecutive illustrations and numbers text chapters independently`() {
        val volume = CopynovelModels.CopyVolumeSummary(
            id = "7",
            name = "第七卷",
            contents = listOf(
                entry(name = "序章", type = 1, start = 0, end = 1),
                entry(name = "", type = 2, content = "https://cdn/a.jpg"),
                entry(name = "", type = 2, content = "https://cdn/b.jpg"),
                entry(name = "", type = 2, content = "ftp://invalid"),
                entry(name = "第一章", type = 1, start = 1, end = 2),
                entry(name = "未知", type = 0),
                entry(name = "第二章", type = 1, start = 2, end = 3),
            ),
        )

        val grouped = CopynovelModels.groupVolumeEntries(volume)

        assertEquals(listOf("序章", "插图 (2P)", "第一章", "第二章"), grouped.map { it.title })
        assertEquals(listOf("7-e0", "7-e1", "7-e4", "7-e6"), grouped.map { it.chapterId })
        // The third image row had an unsupported scheme and is dropped from the group.
        assertEquals(
            listOf("https://cdn/a.jpg", "https://cdn/b.jpg"),
            grouped[1].imageUrls,
        )
        assertTrue(grouped[1].isImageGroup)
        assertNull(grouped[1].textEntry)
        assertEquals(1, grouped[1].entryIndex)
        assertEquals(4, grouped[2].entryIndex)
    }

    @Test
    fun `buildVolumeChapters exposes refs with volume titles and canonical URLs`() {
        val volume = CopynovelModels.CopyVolumeSummary(
            id = "3",
            name = "第三卷",
            contents = listOf(entry(name = "第三卷 序章", type = 1, start = 0, end = 1)),
        )

        val chapters = CopynovelModels.buildVolumeChapters("overlord", volume)

        assertEquals(1, chapters.size)
        assertEquals("3-e0", chapters.single().id)
        assertEquals("序章", chapters.single().title)
        assertEquals("第三卷", chapters.single().volumeTitle)
        assertEquals("https://www.mangacopy.com/book/overlord/volume/3-e0", chapters.single().url)
    }

    @Test
    fun `findGroupIndex prefers an exact row and otherwise falls back to the enclosing group`() {
        val grouped = listOf(
            CopynovelModels.GroupedEntry(0, "7-e0", "A", isImageGroup = false),
            CopynovelModels.GroupedEntry(1, "7-e1", "插图 (2P)", isImageGroup = true),
            CopynovelModels.GroupedEntry(4, "7-e4", "B", isImageGroup = false),
        )

        assertEquals(0, CopynovelModels.findGroupIndex(grouped, 0))
        assertEquals(1, CopynovelModels.findGroupIndex(grouped, 2))
        assertEquals(2, CopynovelModels.findGroupIndex(grouped, 4))
        assertEquals(2, CopynovelModels.findGroupIndex(grouped, 99))
        assertEquals(0, CopynovelModels.findGroupIndex(grouped, -1))
        assertEquals(0, CopynovelModels.findGroupIndex(emptyList(), 10))
    }

    private fun entry(
        name: String,
        type: Int,
        start: Int = -1,
        end: Int = -1,
        content: String? = null,
    ) = CopynovelModels.CopyContentEntry(
        name = name,
        contentType = type,
        content = content,
        startLines = start,
        endLines = end,
    )
}
