package com.raven.app.feature.settings

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DESIGN_SYSTEM v4.0 gates for settings sheets: commit sheets must expose the standard single-view
 * Cancel/Done top bar (leading cancel + trailing done), read-only sheets must expose a trailing
 * done action, and no sheet may keep a duplicated bottom cancel/commit row.
 */
class SettingsSheetTopBarTest {

    private fun repoRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "feature/settings").isDirectory) {
                return current
            }
            current = current.parentFile
        }
        error("Unable to resolve Raven repository root from ${System.getProperty("user.dir")}")
    }

    private fun settingsSource(relativePath: String): String =
        File(repoRoot(), "feature/settings/src/main/kotlin/com/raven/app/feature/settings/$relativePath").readText()

    private fun designSystemSource(relativePath: String): String =
        File(repoRoot(), "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/$relativePath").readText()

    private val commitSheets = listOf(
        "SiteAccountCookieImport.kt",
        "PrivacyPinSetupSheet.kt",
        "DecoyPinSetupSheet.kt",
        "VerifyDisableAppLockSheet.kt",
        "NetworkDiagnosticsSheet.kt",
        "CustomTagTranslationEditor.kt",
        "lansync/LanRenameSheet.kt",
        "lansync/LanQrImportSheet.kt",
        "lansync/LanPullPreviewSheet.kt",
        "lansync/LanMediaSelectionSheet.kt",
        "lansync/LanConnectionSheets.kt",
    )

    private val doneOnlySheets = listOf(
        "SettingsPlaybackSheets.kt",
        "SettingsSheets.kt",
        "FeedbackLogOptions.kt",
        "OfflineCleanupPreview.kt",
        "LauncherAppearanceSettings.kt",
        "ChallengeSessionSettings.kt",
        "UpdateAvailableSheet.kt",
        "PrivateSpaceSettings.kt",
        "lansync/LanQrDisplaySheet.kt",
    )

    @Test
    fun designSystemSheetExposesLeadingAndTrailingSlots() {
        val sheet = designSystemSource("component/RavenBottomSheet.kt")
        assertTrue("RavenBottomSheet must accept a leadingAction slot", sheet.contains("leadingAction: (@Composable () -> Unit)? = null"))
        val surface = designSystemSource("component/RavenSheetSurface.kt")
        assertTrue("sheet header must render the leading slot", surface.contains("leadingAction?.invoke()"))
        val topBar = designSystemSource("component/RavenSheetTopBar.kt")
        listOf("fun RavenSheetCancelAction(", "fun RavenSheetDoneAction(", "RavenTextButton(", "RavenButtonSize.Small").forEach { marker ->
            assertTrue("sheet top bar must provide $marker", topBar.contains(marker))
        }
    }

    @Test
    fun settingsCommitSheetsUseCancelDoneTopBar() {
        commitSheets.forEach { fileName ->
            val source = settingsSource(fileName)
            assertTrue("$fileName must wire leadingAction", source.contains("leadingAction = {"))
            assertTrue("$fileName must wire trailingAction", source.contains("trailingAction = {"))
            assertTrue("$fileName must use RavenSheetCancelAction", source.contains("RavenSheetCancelAction("))
            assertTrue("$fileName must use RavenSheetDoneAction", source.contains("RavenSheetDoneAction("))
        }
    }

    @Test
    fun settingsReadOnlySheetsExposeTrailingDone() {
        doneOnlySheets.forEach { fileName ->
            val source = settingsSource(fileName)
            assertTrue("$fileName must wire trailingAction", source.contains("trailingAction = {"))
            assertTrue("$fileName must use RavenSheetDoneAction", source.contains("RavenSheetDoneAction("))
        }
    }

    @Test
    fun sheetDoneActionsRouteThroughSharedCommitPaths() {
        assertTrue(settingsSource("MainPinActions.kt").contains("internal fun submitMainPin("))
        assertTrue(settingsSource("DecoyPinActions.kt").contains("internal fun submitDecoyPin("))
        assertTrue(settingsSource("VerifyDisableAppLockSheet.kt").contains("internal fun submitDisableAppLock("))
        assertTrue(settingsSource("PrivacyPinSetupSheet.kt").contains("submitMainPin(hasExistingPin, onSavePin, form)"))
        assertTrue(settingsSource("DecoyPinSetupSheet.kt").contains("submitDecoyPin(onSaveDecoyPin, form)"))
        assertTrue(settingsSource("VerifyDisableAppLockSheet.kt").contains("submitDisableAppLock(onConfirmDisable, form)"))
        assertTrue(settingsSource("NetworkDiagnosticsSheet.kt").contains("onRunProbe(selectedId)"))
        assertTrue(settingsSource("SiteAccountCookieImport.kt").contains("onClick = onImportCookies"))
    }

    @Test
    fun sheetBodiesNoLongerDuplicateBottomCancelOrCommitRows() {
        assertFalse(settingsSource("SiteAccountCookieImport.kt").contains("CookieImportActions("))
        assertFalse(settingsSource("VerifyDisableAppLockSheet.kt").contains("DisableLockActions("))
        assertFalse(settingsSource("PrivacyPinSetupSheet.kt").contains("MainPinActions(hasExistingPin, onSavePin"))
        assertFalse(settingsSource("DecoyPinSetupSheet.kt").contains("DecoyPinActions(hasDecoyPin, onSaveDecoyPin"))
        listOf(
            "lansync/LanRenameSheet.kt",
            "lansync/LanQrImportSheet.kt",
            "lansync/LanPullPreviewSheet.kt",
            "lansync/LanMediaSelectionSheet.kt",
            "lansync/LanConnectionSheets.kt",
            "lansync/LanQrDisplaySheet.kt",
            "FeedbackLogOptions.kt",
            "SettingsSheets.kt",
        ).forEach { fileName ->
            assertFalse(
                "$fileName must not keep a duplicated bottom commit button",
                settingsSource(fileName).contains("SettingsPrimaryButton("),
            )
        }
    }
}