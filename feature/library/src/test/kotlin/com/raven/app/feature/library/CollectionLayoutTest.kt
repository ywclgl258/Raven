package com.raven.app.feature.library

import org.junit.Assert.assertEquals
import org.junit.Test

class CollectionLayoutTest {

    @Test
    fun `collection waterfall adapts through design system grid columns`() {
        assertEquals(2, computeCollectionWaterfallColumns(360))
        assertEquals(3, computeCollectionWaterfallColumns(599))
        assertEquals(3, computeCollectionWaterfallColumns(600))
        assertEquals(4, computeCollectionWaterfallColumns(839))
        assertEquals(4, computeCollectionWaterfallColumns(840))
        assertEquals(6, computeCollectionWaterfallColumns(1400))
        assertEquals(8, computeCollectionWaterfallColumns(1600))
    }

    @Test
    fun `collection layout defaults to waterfall and toggles both ways`() {
        assertEquals(LibraryCollectionLayout.WATERFALL, defaultCollectionLayout())
        assertEquals(LibraryCollectionLayout.LIST, LibraryCollectionLayout.WATERFALL.toggled())
        assertEquals(LibraryCollectionLayout.WATERFALL, LibraryCollectionLayout.LIST.toggled())
    }
}
