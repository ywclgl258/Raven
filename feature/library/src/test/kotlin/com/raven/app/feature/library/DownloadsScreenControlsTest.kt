package com.raven.app.feature.library

import androidx.compose.runtime.mutableStateOf
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsScreenControlsTest {

    private val item = sampleDownload(
        id = "d1",
        siteId = SiteId.NHENTAI,
        mediaId = "d1",
        kind = DownloadKind.COMIC,
        status = DownloadStatus.QUEUED,
    )
    private val group = DownloadGroupSummary(name = "精选", itemCount = 1, completedCount = 0, totalBytes = 1L)

    private class States {
        val activeMenuTarget = mutableStateOf<com.raven.app.core.model.DownloadItem?>(null)
        val groupEditTarget = mutableStateOf<com.raven.app.core.model.DownloadItem?>(null)
        val deleteConfirmTarget = mutableStateOf<com.raven.app.core.model.DownloadItem?>(null)
        val upscaleConfirmTargets = mutableStateOf<List<com.raven.app.core.model.DownloadItem>?>(null)
        val showCleanCompletedConfirm = mutableStateOf(false)
        val includePinnedInClean = mutableStateOf(false)
        val showBatchGroupSheet = mutableStateOf(false)
        val showBatchDeleteConfirm = mutableStateOf(false)
        val includePinnedInBatchDelete = mutableStateOf(false)
        val showLayoutSheet = mutableStateOf(false)
        val showGroupManager = mutableStateOf(false)
        val showGroupCreator = mutableStateOf(false)
        val renameGroupTarget = mutableStateOf<DownloadGroupSummary?>(null)
        val clearGroupTarget = mutableStateOf<DownloadGroupSummary?>(null)
        val standaloneLayout = mutableStateOf(LibraryCollectionLayout.WATERFALL)
        val searchExpanded = mutableStateOf(false)
    }

    private fun controls(states: States = States()) = DownloadsScreenControls(
        itemDialogs = DownloadsItemDialogState(
            states.groupEditTarget,
            states.deleteConfirmTarget,
            states.upscaleConfirmTargets,
        ),
        organization = DownloadsOrganizationState(
            states.showLayoutSheet,
            states.showGroupManager,
            states.showGroupCreator,
            states.renameGroupTarget,
            states.clearGroupTarget,
        ),
        batch = DownloadsBatchState(
            states.showBatchGroupSheet,
            states.showBatchDeleteConfirm,
            states.includePinnedInBatchDelete,
        ),
        list = DownloadsListState(
            states.activeMenuTarget,
            states.showCleanCompletedConfirm,
            states.includePinnedInClean,
            states.standaloneLayout,
            states.searchExpanded,
        ),
    )

    @Test
    fun `every overlay layer starts hidden and reads straight through the provided state`() {
        val states = States()
        val controls = controls(states)

        assertFalse(controls.hasOrganizationSheet)
        assertFalse(controls.hasItemDialog)
        assertFalse(controls.hasBatchDialog)
        assertNull(controls.activeMenuTarget)
        assertEquals(LibraryCollectionLayout.WATERFALL, controls.standaloneLayout)
        assertFalse(controls.searchExpanded)

        controls.activeMenuTarget = item
        assertEquals(item, states.activeMenuTarget.value)
        assertEquals(item, controls.activeMenuTarget)

        controls.standaloneLayout = LibraryCollectionLayout.LIST
        assertEquals(LibraryCollectionLayout.LIST, states.standaloneLayout.value)

        controls.searchExpanded = true
        assertTrue(controls.searchExpanded)
    }

    @Test
    fun `organization sheets open for layout manager creator rename and clear targets`() {
        val states = States()
        val controls = controls(states)

        controls.showLayoutSheet = true
        assertTrue(controls.hasOrganizationSheet)
        controls.showLayoutSheet = false
        assertFalse(controls.hasOrganizationSheet)

        controls.showGroupManager = true
        assertTrue(controls.hasOrganizationSheet)
        controls.showGroupManager = false

        controls.showGroupCreator = true
        assertTrue(controls.hasOrganizationSheet)
        controls.showGroupCreator = false

        controls.renameGroupTarget = group
        assertTrue(controls.hasOrganizationSheet)
        controls.renameGroupTarget = null
        assertFalse(controls.hasOrganizationSheet)

        controls.clearGroupTarget = group
        assertTrue(controls.hasOrganizationSheet)
    }

    @Test
    fun `item dialogs and batch dialogs report their own layer independently`() {
        val states = States()
        val controls = controls(states)

        controls.groupEditTarget = item
        assertTrue(controls.hasItemDialog)
        assertFalse(controls.hasBatchDialog)
        controls.groupEditTarget = null
        assertFalse(controls.hasItemDialog)

        controls.deleteConfirmTarget = item
        assertTrue(controls.hasItemDialog)
        controls.deleteConfirmTarget = null

        controls.upscaleConfirmTargets = listOf(item)
        assertTrue(controls.hasItemDialog)
        controls.upscaleConfirmTargets = null
        assertFalse(controls.hasItemDialog)

        controls.showBatchGroupSheet = true
        assertTrue(controls.hasBatchDialog)
        controls.showBatchDeleteConfirm = true
        assertTrue(controls.hasBatchDialog)
        controls.showBatchGroupSheet = false
        assertTrue(controls.hasBatchDialog)
        controls.showBatchDeleteConfirm = false
        assertFalse(controls.hasBatchDialog)
    }
}
