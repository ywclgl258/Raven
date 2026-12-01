package com.raven.app.feature.settings

import com.raven.app.feature.settings.lansync.LanSyncDialog
import com.raven.app.feature.settings.lansync.visibleLanSyncDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanSyncDialogTest {
    @Test
    fun pendingSnapshotWaitsForRenameAndAppearsWhenRenameCloses() {
        val rename = LanSyncDialog.RENAME
        assertEquals(rename, visibleLanSyncDialog(rename, mediaPending = false, previewPending = false))
        assertEquals(rename, visibleLanSyncDialog(rename, mediaPending = false, previewPending = true))
        assertEquals(LanSyncDialog.PREVIEW, visibleLanSyncDialog(null, mediaPending = false, previewPending = true))
    }

    @Test
    fun mediaOfferAndSnapshotAreShownInOrderAfterLocalActionCloses() {
        assertEquals(LanSyncDialog.MANUAL, visibleLanSyncDialog(LanSyncDialog.MANUAL, true, true))
        assertEquals(LanSyncDialog.MEDIA, visibleLanSyncDialog(null, true, true))
        assertEquals(LanSyncDialog.PREVIEW, visibleLanSyncDialog(null, false, true))
        assertNull(visibleLanSyncDialog(null, false, false))
    }
}
