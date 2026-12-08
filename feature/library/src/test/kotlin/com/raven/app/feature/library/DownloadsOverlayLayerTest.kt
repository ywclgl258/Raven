package com.raven.app.feature.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regression tests for the six-slot downloads overlay arbitration. Only one overlay may be composed
 * at a time, and sub-dialogs opened from the item menu must outrank the stale parent menu flag.
 */
class DownloadsOverlayLayerTest {

    private fun resolve(
        organization: Boolean = false,
        itemMenu: Boolean = false,
        metadata: Boolean = false,
        batch: Boolean = false,
        itemDialogs: Boolean = false,
        clean: Boolean = false,
    ): DownloadsOverlayLayer? = resolveDownloadsOverlayLayer(
        showOrganization = organization,
        showItemMenu = itemMenu,
        showMetadata = metadata,
        showBatch = batch,
        showItemDialogs = itemDialogs,
        showClean = clean,
    )

    @Test
    fun `all slots closed resolves to no overlay`() {
        assertNull(resolve())
    }

    @Test
    fun `each individual slot maps to its own layer`() {
        assertEquals(DownloadsOverlayLayer.ORGANIZATION, resolve(organization = true))
        assertEquals(DownloadsOverlayLayer.ITEM_MENU, resolve(itemMenu = true))
        assertEquals(DownloadsOverlayLayer.METADATA, resolve(metadata = true))
        assertEquals(DownloadsOverlayLayer.BATCH, resolve(batch = true))
        assertEquals(DownloadsOverlayLayer.ITEM_DIALOGS, resolve(itemDialogs = true))
        assertEquals(DownloadsOverlayLayer.CLEAN, resolve(clean = true))
    }

    @Test
    fun `sub-dialogs opened from the item menu outrank the stale menu flag`() {
        assertEquals(DownloadsOverlayLayer.METADATA, resolve(itemMenu = true, metadata = true))
        assertEquals(DownloadsOverlayLayer.ITEM_DIALOGS, resolve(itemMenu = true, itemDialogs = true))
        assertEquals(
            DownloadsOverlayLayer.METADATA,
            resolve(itemMenu = true, metadata = true, itemDialogs = true),
        )
    }

    @Test
    fun `the full priority chain always yields exactly one deterministic layer`() {
        assertEquals(
            DownloadsOverlayLayer.METADATA,
            resolve(organization = true, itemMenu = true, metadata = true, batch = true, itemDialogs = true, clean = true),
        )
        assertEquals(
            DownloadsOverlayLayer.ITEM_DIALOGS,
            resolve(organization = true, itemMenu = true, batch = true, itemDialogs = true, clean = true),
        )
        assertEquals(
            DownloadsOverlayLayer.ITEM_MENU,
            resolve(organization = true, itemMenu = true, batch = true, clean = true),
        )
        assertEquals(
            DownloadsOverlayLayer.ORGANIZATION,
            resolve(organization = true, batch = true, clean = true),
        )
        assertEquals(
            DownloadsOverlayLayer.BATCH,
            resolve(batch = true, clean = true),
        )
        assertEquals(
            DownloadsOverlayLayer.CLEAN,
            resolve(clean = true),
        )
    }
}
