package com.raven.app.feature.browse

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regression tests for the action-sheet / shelf-picker mutual exclusion. The resolver is the single
 * source of truth used by `MediaCardActionAndShelfHost`, so two `ModalBottomSheet`s can never be
 * composed at the same time.
 */
class MediaCardSheetExclusionTest {

    private fun item(id: String) = MediaItem(
        siteId = SiteId.R34V,
        id = id,
        url = "https://rule34video.com/video/$id/",
        kind = MediaKind.VIDEO,
        title = "item-$id",
    )

    @Test
    fun `no target means no sheet layer`() {
        assertNull(resolveMediaCardSheetLayer(actionTarget = null, shelfPickerTarget = null))
    }

    @Test
    fun `only the action target opens the action sheet`() {
        assertEquals(
            MediaCardSheetLayer.ACTION,
            resolveMediaCardSheetLayer(actionTarget = item("a"), shelfPickerTarget = null),
        )
    }

    @Test
    fun `only the shelf target opens the shelf picker`() {
        assertEquals(
            MediaCardSheetLayer.SHELF_PICKER,
            resolveMediaCardSheetLayer(actionTarget = null, shelfPickerTarget = item("b")),
        )
    }

    @Test
    fun `both targets present resolves to exactly one shelf picker and never stacks sheets`() {
        assertEquals(
            MediaCardSheetLayer.SHELF_PICKER,
            resolveMediaCardSheetLayer(actionTarget = item("a"), shelfPickerTarget = item("b")),
        )
    }

    @Test
    fun `each target independently selects a distinct layer`() {
        val layers = listOf(
            resolveMediaCardSheetLayer(item("a"), null),
            resolveMediaCardSheetLayer(null, item("b")),
        )

        assertEquals(2, layers.size)
        assertEquals(layers.size, layers.toSet().size)
    }
}
