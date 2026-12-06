package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.component.GRID_DEFAULT_MAX_COLUMNS
import com.raven.app.core.designsystem.component.GRID_EXTRA_LARGE_MAX_COLUMNS
import com.raven.app.core.designsystem.component.MANGA_MIN_CARD_WIDTH_DP
import com.raven.app.core.designsystem.component.VIDEO_MIN_CARD_WIDTH_DP
import com.raven.app.core.designsystem.component.resolveGridColumns
import com.raven.app.core.designsystem.component.resolveMaxGridColumns
import com.raven.app.core.designsystem.theme.RavenLayout
import org.junit.Assert.assertEquals
import org.junit.Test

class RavenGridColumnsTest {

    @Test
    fun `manga grid formula matches all v3_1 breakpoints`() {
        val expected = listOf(
            360 to 2,
            600 to 3,
            840 to 4,
            960 to 4,
            1024 to 5,
            1280 to 6,
        )
        expected.forEach { (widthDp, expectedCols) ->
            assertEquals(
                "Manga columns mismatch at ${widthDp}dp",
                expectedCols,
                resolveGridColumns(widthDp, MANGA_MIN_CARD_WIDTH_DP, resolveMaxGridColumns(widthDp)),
            )
        }
    }

    @Test
    fun `video grid formula matches all v3_1 breakpoints including 600dp equals 2`() {
        val expected = listOf(
            360 to 2,
            600 to 2,
            840 to 3,
            960 to 4,
            1024 to 4,
            1280 to 5,
        )
        expected.forEach { (widthDp, expectedCols) ->
            assertEquals(
                "Video columns mismatch at ${widthDp}dp",
                expectedCols,
                resolveGridColumns(widthDp, VIDEO_MIN_CARD_WIDTH_DP, resolveMaxGridColumns(widthDp)),
            )
        }
    }

    @Test
    fun `extra large widths lift ceiling from 6 to 8 columns`() {
        assertEquals(GRID_DEFAULT_MAX_COLUMNS, resolveMaxGridColumns(1599))
        assertEquals(GRID_EXTRA_LARGE_MAX_COLUMNS, resolveMaxGridColumns(1600))

        assertEquals(8, resolveGridColumns(1600, MANGA_MIN_CARD_WIDTH_DP, resolveMaxGridColumns(1600)))
        assertEquals(6, resolveGridColumns(1600, VIDEO_MIN_CARD_WIDTH_DP, resolveMaxGridColumns(1600)))
        assertEquals(8, resolveGridColumns(1920, VIDEO_MIN_CARD_WIDTH_DP, resolveMaxGridColumns(1920)))
        assertEquals(8, resolveGridColumns(2560, MANGA_MIN_CARD_WIDTH_DP, resolveMaxGridColumns(2560)))
    }

    @Test
    fun `compact and degenerate widths enforce minimum 2-column lower bound`() {
        listOf(0, 200, 320, 360).forEach { widthDp ->
            assertEquals(2, resolveGridColumns(widthDp, MANGA_MIN_CARD_WIDTH_DP))
            assertEquals(2, resolveGridColumns(widthDp, VIDEO_MIN_CARD_WIDTH_DP))
        }
        assertEquals(2, RavenLayout.gridSpecForWidth(360).galleryGridColumns)
        assertEquals(2, RavenLayout.gridSpecForWidth(600).videoGridColumns)
        assertEquals(3, RavenLayout.gridSpecForWidth(600).galleryGridColumns)
    }
}
