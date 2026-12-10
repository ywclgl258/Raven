package com.raven.app.feature.library

import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadSectionRowsTest {

    private fun item(id: String) = DownloadItem(
        id = id,
        siteId = SiteId.MANGACOPY,
        mediaId = "media-$id",
        url = "https://example.test/$id",
        title = "item $id",
        kind = DownloadKind.COMIC,
        status = DownloadStatus.COMPLETED,
    )

    private fun section(key: String, items: List<DownloadItem>, collapsed: Boolean = false) =
        DownloadSection(key = key, title = key, items = items, isCollapsed = collapsed)

    private fun state(
        sections: List<DownloadSection> = emptyList(),
        allItems: List<DownloadItem> = emptyList(),
        groupMode: DownloadGroupMode = DownloadGroupMode.NONE,
    ) = DownloadsUiState(sections = sections, items = allItems, groupMode = groupMode)

    @Test
    fun `empty downloads collapse into one empty row`() {
        assertEquals(listOf(DownloadSectionRow.Empty), downloadSectionRows(state()))
    }

    @Test
    fun `ungrouped downloads skip section headers`() {
        val one = item("a")
        val rows = downloadSectionRows(
            state(sections = listOf(section("s1", listOf(one))), allItems = listOf(one)),
        )
        assertEquals(listOf<DownloadSectionRow>(DownloadSectionRow.Cards("s1", listOf(one))), rows)
    }

    @Test
    fun `grouped downloads emit a header before each section`() {
        val one = item("a")
        val two = item("b")
        val first = section("s1", listOf(one))
        val second = section("s2", listOf(two))
        val rows = downloadSectionRows(
            state(
                sections = listOf(first, second),
                allItems = listOf(one, two),
                groupMode = DownloadGroupMode.SITE,
            ),
        )
        assertEquals(
            listOf<DownloadSectionRow>(
                DownloadSectionRow.Header(first),
                DownloadSectionRow.Cards("s1", listOf(one)),
                DownloadSectionRow.Header(second),
                DownloadSectionRow.Cards("s2", listOf(two)),
            ),
            rows,
        )
    }

    @Test
    fun `collapsed sections keep the header and drop the cards`() {
        val one = item("a")
        val collapsed = section("s1", listOf(one), collapsed = true)
        val rows = downloadSectionRows(
            state(sections = listOf(collapsed), allItems = listOf(one), groupMode = DownloadGroupMode.SITE),
        )
        assertEquals(listOf<DownloadSectionRow>(DownloadSectionRow.Header(collapsed)), rows)
        assertTrue(rows.none { it is DownloadSectionRow.Cards })
    }
}
