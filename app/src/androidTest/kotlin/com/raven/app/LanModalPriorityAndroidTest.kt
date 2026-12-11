package com.raven.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.SiteId
import com.raven.app.core.security.BackupSummary
import com.raven.app.feature.settings.SettingsNavigator
import com.raven.app.feature.settings.lansync.LanSyncPullPreviewUi
import com.raven.app.feature.settings.lansync.LanSyncScreenActions
import com.raven.app.feature.settings.lansync.LanSyncScreenContent
import com.raven.app.feature.settings.lansync.LanSyncUiState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LanModalPriorityAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun deferredSnapshotCanBeMergedAfterRename() = exerciseDeferredPreview(confirm = true)

    @Test fun deferredSnapshotCanBeCancelledAfterRename() = exerciseDeferredPreview(confirm = false)

    private fun exerciseDeferredPreview(confirm: Boolean) {
        val state = mutableStateOf(LanSyncUiState(localDeviceName = "旧设备名"))
        val choices = mutableListOf<Boolean>()
        fun finishPreview(merge: Boolean) {
            choices += merge
            state.value = state.value.copy(pullPreview = null)
        }

        compose.setContent {
            RavenTheme {
                LanSyncScreenContent(
                    uiState = state.value,
                    navigator = TestNavigator,
                    actions = LanSyncScreenActions(
                        onToggleDiscoverable = {},
                        onRefreshDiscovery = {},
                        onRegeneratePin = {},
                        onUpdateDeviceName = { state.value = state.value.copy(localDeviceName = it) },
                        onSelectSyncMode = {},
                        onSyncWithPeer = { _, _, _ -> },
                        onManualSync = { _, _, _ -> },
                        onConfirmPullPreview = { finishPreview(true) },
                        onCancelPullPreview = { finishPreview(false) },
                        onRemoveTrustedPeer = {},
                    ),
                )
            }
        }

        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag("lan_sync_device_name_row"))
        compose.onNodeWithTag("lan_sync_device_name_row").performClick()
        compose.onNodeWithTag("lan_sync_rename_input").performTextReplacement("编辑中的设备名")
        compose.runOnIdle { state.value = state.value.copy(pullPreview = preview) }

        compose.onNodeWithTag("lan_sync_rename_input").assertTextContains("编辑中的设备名")
        compose.onNodeWithTag("lan_sync_pull_preview_sheet").assertDoesNotExist()
        compose.onNodeWithTag("lan_sync_rename_submit").performClick()
        compose.onNodeWithTag("lan_sync_rename_input").assertDoesNotExist()
        compose.onNodeWithTag("lan_sync_pull_preview_sheet").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("编辑中的设备名", state.value.localDeviceName)
            assertEquals(preview, state.value.pullPreview)
            assertEquals(emptyList<Boolean>(), choices)
        }

        if (confirm) compose.onNodeWithTag("lan_sync_confirm_pull_button").performClick()
        else compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("lan_sync_pull_preview_sheet").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(confirm), choices) }
    }

    private val preview = LanSyncPullPreviewUi(
        peerDeviceId = "device", peerDeviceName = "远端设备", peerEndpoint = "", peerAppVersion = "",
        fetchedAtMs = 1, warnings = emptyList(), diffText = "新增一条收藏",
        summary = BackupSummary(
            schemaVersion = 1, exportedAt = 1, appVersion = "", watchProgressCount = 0,
            readingProgressCount = 0, favoritesCount = 1, shelvesCount = 0, shelfItemsCount = 0,
            smartShelvesCount = 0, pageBookmarksCount = 0, timeBookmarksCount = 0, imageFavoritesCount = 0,
            tagSubscriptionsCount = 0, savedSearchesCount = 0, updateInboxCount = 0, blockedTermsCount = 0,
            searchHistoryCount = 0, siteIdsPresent = emptySet(), retiredSiteIdsPresent = emptySet(),
        ),
    )

    private object TestNavigator : SettingsNavigator {
        override fun openSiteFunctions(siteId: SiteId) = Unit
        override fun openSiteAccount(siteId: SiteId) = Unit
        override fun openTagDictionary() = Unit
        override fun openBackupRestore() = Unit
        override fun openLanSync() = Unit
        override fun openFeedback() = Unit
        override fun openStorageMigration() = Unit
        override fun openStorageHealth() = Unit
        override fun openDuplicateScanner() = Unit
        override fun launchWebViewAuth(siteId: SiteId) = Unit
        override fun openAppUpdateInstaller(apkFile: File) = Unit
        override fun navigateBack() = Unit
    }
}
