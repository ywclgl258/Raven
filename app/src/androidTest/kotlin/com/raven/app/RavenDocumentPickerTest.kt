package com.raven.app

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.UiAutomation
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.model.RavenRoute
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

class RavenDocumentPickerTest {
    private val compose = createEmptyComposeRule()
    @get:Rule val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS))
        .around(compose)

    @Test
    fun backupCompletesWhenHostIsRecreatedWithSystemSaveDialogOpen() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        dismissBlockingSystemDialog(InstrumentationRegistry.getInstrumentation().uiAutomation)
        val intent = MainActivityIntentContract.createNavigateIntent(context, RavenRoute.BackupRestore())
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("backup_restore_screen").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("backup_export_password_field").performScrollTo().performTextInput("test-backup-123")
            compose.onNodeWithTag("backup_export_confirm_field").performScrollTo().performTextInput("test-backup-123")
            var original: MainActivity? = null
            scenario.onActivity { original = it }
            // Launch through the button action even if the password IME is still covering it.
            compose.onNodeWithTag("backup_export_submit_button")
                .performScrollTo()
                .assertIsEnabled()
                .performSemanticsAction(SemanticsActions.OnClick)
            waitForSystemSaveButton()
            scenario.onActivity { it.recreate() }
            waitForSystemSaveButton().performAction(AccessibilityNodeInfo.ACTION_CLICK)
            compose.waitUntil(20_000) { original?.isDestroyed == true }
            compose.waitUntil(45_000) {
                runCatching {
                    compose.onNode(hasScrollToNodeAction())
                        .performScrollToNode(hasTestTag("backup_export_success_banner"))
                }.isSuccess &&
                    compose.onAllNodesWithTag("backup_export_success_banner").fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.O)
    @Test
    fun installerRestoresVerifiedFileWhileSettingsIsOpenAndClearsItOnDenial() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        org.junit.Assume.assumeFalse(context.packageManager.canRequestPackageInstalls())
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        dismissBlockingSystemDialog(automation)
        val folder = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File.createTempFile("picker-regression-", ".apk", folder)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.waitUntil(20_000) { compose.onAllNodesWithTag("browse_home_screen").fetchSemanticsNodes().isNotEmpty() }
                lateinit var original: MainActivity
                scenario.onActivity {
                    original = it
                    it.openAppUpdateInstaller(apk)
                }
                compose.waitUntil(20_000) {
                    if (dismissBlockingSystemDialog(automation)) return@waitUntil false
                    val packageName = automation.rootInActiveWindow?.packageName?.toString()
                    packageName != null && packageName != context.packageName && packageName != SYSTEM_ANDROID_PACKAGE
                }
                scenario.onActivity { stopped ->
                    val state = android.os.Bundle()
                    instrumentation.callActivityOnSaveInstanceState(stopped, state)
                    assertEquals(apk.absolutePath, state.getString("pending_install_apk"))
                    stopped.recreate()
                }
                automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                waitForAppReturnAfterRecreated(automation, context.packageName, original)
                scenario.onActivity { resumed ->
                    val state = android.os.Bundle()
                    instrumentation.callActivityOnSaveInstanceState(resumed, state)
                    org.junit.Assert.assertNull(state.getString("pending_install_apk"))
                }
            }
        } finally {
            apk.delete()
        }
    }

    private fun waitForAppReturnAfterRecreated(
        automation: UiAutomation,
        expectedPackage: String,
        original: MainActivity,
        timeoutMs: Long = 20_000L,
    ) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        var retriedBack = false
        while (SystemClock.elapsedRealtime() < deadline) {
            if (dismissBlockingSystemDialog(automation)) {
                val activePkg = automation.rootInActiveWindow?.packageName?.toString()
                if (!retriedBack && activePkg != null && activePkg != expectedPackage && activePkg != SYSTEM_ANDROID_PACKAGE) {
                    automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    retriedBack = true
                }
                continue
            }
            val activePkg = automation.rootInActiveWindow?.packageName?.toString()
            if (activePkg == expectedPackage && original.isDestroyed) {
                return
            }
            SystemClock.sleep(50)
        }
        error(
            "Did not return to $expectedPackage after dismissing installer settings " +
                "(originalDestroyed=${original.isDestroyed}, ${describeActiveWindow(automation)})",
        )
    }

    private fun waitForSystemSaveButton(timeoutMs: Long = 20_000L): AccessibilityNodeInfo {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (dismissBlockingSystemDialog(automation)) continue
            val root = automation.rootInActiveWindow
            if (root != null && root.packageName?.contains("documentsui", ignoreCase = true) == true) {
                findSaveAction(root)?.let { return it }
            }
            for (window in automation.windows) {
                val windowRoot = window.root ?: continue
                if (windowRoot.packageName?.contains("documentsui", ignoreCase = true) == true) {
                    findSaveAction(windowRoot)?.let { return it }
                }
            }
            SystemClock.sleep(50)
        }
        error("System document picker did not show its Save action (${describeActiveWindow(automation)})")
    }

    private fun dismissBlockingSystemDialog(automation: UiAutomation): Boolean {
        val root = automation.rootInActiveWindow ?: return false
        if (root.packageName?.toString() != SYSTEM_ANDROID_PACKAGE) return false
        for (buttonId in SYSTEM_DIALOG_DISMISS_IDS) {
            val button = root.findAccessibilityNodeInfosByViewId(buttonId).firstOrNull { it.isEnabled }
            val clickable = button?.let(::findClickableAncestor)
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                SystemClock.sleep(250)
                return true
            }
        }
        if (!hasCrashOrAnrPromptText(root)) return false
        val fallbackButton = findButtonByLabels(root, SYSTEM_DIALOG_DISMISS_LABELS)
        if (fallbackButton != null && fallbackButton.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            SystemClock.sleep(250)
            return true
        }
        return false
    }

    private fun hasCrashOrAnrPromptText(root: AccessibilityNodeInfo): Boolean {
        val texts = collectWindowDescriptors(root, limit = 16)
        return texts.any {
            it.contains("isn't responding", ignoreCase = true) ||
                it.contains("keeps stopping", ignoreCase = true)
        }
    }

    private fun findButtonByLabels(node: AccessibilityNodeInfo, labels: List<String>): AccessibilityNodeInfo? {
        val nodeText = node.text?.toString().orEmpty()
        val nodeDesc = node.contentDescription?.toString().orEmpty()
        if (node.isEnabled && labels.any { label ->
                nodeText.equals(label, ignoreCase = true) || nodeDesc.equals(label, ignoreCase = true)
            }
        ) {
            findClickableAncestor(node)?.let { return it }
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findButtonByLabels(child, labels)?.let { return it }
        }
        return null
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) return current
            current = current.parent
        }
        return null
    }

    private fun describeActiveWindow(automation: UiAutomation): String {
        val root = automation.rootInActiveWindow ?: return "package=null, nodes=[]"
        val pkg = root.packageName?.toString()
        val nodes = collectWindowDescriptors(root, limit = 8)
        return "package=$pkg, nodes=$nodes"
    }

    private fun collectWindowDescriptors(root: AccessibilityNodeInfo, limit: Int): List<String> {
        val collected = LinkedHashSet<String>()
        fun visit(node: AccessibilityNodeInfo) {
            if (collected.size >= limit) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName?.trim().orEmpty()
            val summary = listOf(text, desc, viewId).filter { it.isNotEmpty() }.joinToString("|")
            if (summary.isNotEmpty()) collected += summary
            for (index in 0 until node.childCount) {
                if (collected.size >= limit) break
                node.getChild(index)?.let(::visit)
            }
        }
        visit(root)
        return collected.toList()
    }

    private fun findSaveAction(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val labels = listOf(
            node.text?.toString().orEmpty(),
            node.contentDescription?.toString().orEmpty(),
        )
        if (node.isEnabled && labels.any { it.contains("save", ignoreCase = true) || it.contains("保存") }) {
            findClickableAncestor(node)?.let { return it }
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findSaveAction(child)?.let { return it }
        }
        return null
    }

    private companion object {
        const val SYSTEM_ANDROID_PACKAGE = "android"
        val SYSTEM_DIALOG_DISMISS_IDS = listOf(
            "android:id/aerr_wait",
            "android:id/aerr_close",
            "android:id/aerr_restart",
        )
        val SYSTEM_DIALOG_DISMISS_LABELS = listOf("Wait", "Close app", "OK")
    }
}
