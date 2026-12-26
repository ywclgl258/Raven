package com.raven.app.desktop

import com.raven.app.shared.bridge.port.AuthBrowserNavigation
import com.raven.app.shared.bridge.port.AuthBrowserPhase
import com.raven.app.shared.bridge.port.AuthBrowserRequest
import com.raven.app.shared.bridge.port.AuthBrowserResult
import kotlinx.coroutines.test.runTest
import java.awt.event.KeyEvent
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsMvpShellTest {
    @Test
    fun authFsmEnforcesSevenStatesHostAllowlistAndCookieValidation() {
        val ehRequest = AuthBrowserRequest(
            siteId = "ehentai",
            loginUrl = "https://forums.e-hentai.org/index.php?act=Login",
            targetUrl = "https://e-hentai.org/",
            allowedHosts = setOf("forums.e-hentai.org", "e-hentai.org", "challenges.cloudflare.com"),
            requiredCookies = setOf("ipb_member_id", "ipb_pass_hash"),
            optionalCookies = setOf("igneous", "sk"),
        )
        val policy = WindowsSiteAuthPolicy(ehRequest)
        val fsm = WindowsSiteAuthFsm(policy)

        assertEquals(AuthBrowserPhase.RESETTING, fsm.phase)
        assertEquals(AuthBrowserNavigation.BLOCK, fsm.evaluateNavigation("https://e-hentai.org/"))

        assertEquals(AuthBrowserPhase.FORUM, fsm.markResetComplete())
        assertEquals(AuthBrowserNavigation.ALLOW, fsm.evaluateNavigation("https://forums.e-hentai.org/index.php"))
        assertEquals(AuthBrowserNavigation.BLOCK, fsm.evaluateNavigation("https://evil.example/phish"))
        assertEquals(AuthBrowserNavigation.BLOCK, fsm.evaluateNavigation("http://e-hentai.org/"))

        // Invalid ipb_member_id / short pass_hash must fail
        val badCookies = policy.extractAllowedCookies(listOf("ipb_member_id=0; ipb_pass_hash=short; other=xyz"))
        assertEquals(setOf("ipb_member_id", "ipb_pass_hash"), badCookies.keys)
        assertFalse(fsm.advanceToCopyIdentity(badCookies))
        assertEquals(AuthBrowserPhase.FORUM, fsm.phase)

        val goodCookies = policy.extractAllowedCookies(
            listOf("ipb_member_id=12345; ipb_pass_hash=abcdef1234567890abcd; injected=1; bad=a\tb"),
        )
        assertEquals(setOf("ipb_member_id", "ipb_pass_hash"), goodCookies.keys)
        assertTrue(fsm.advanceToCopyIdentity(goodCookies))
        assertEquals(AuthBrowserPhase.COPYING_IDENTITY, fsm.phase)

        assertEquals(AuthBrowserPhase.LOADING_TARGET, fsm.beginTargetLoad())
        assertTrue(fsm.targetVisitStarted)
        assertEquals(AuthBrowserNavigation.ALLOW, fsm.evaluateNavigation("https://e-hentai.org/g/1/a/"))
        assertTrue(fsm.markTargetReady("https://e-hentai.org/"))
        assertEquals(AuthBrowserPhase.TARGET_READY, fsm.phase)
        assertEquals(AuthBrowserPhase.VERIFYING, fsm.beginVerification())

        // Off-target redirect during LOADING_TARGET transitions cleanly to TARGET_FAILED
        val failFsm = WindowsSiteAuthFsm(policy)
        failFsm.markResetComplete()
        assertTrue(failFsm.advanceToCopyIdentity(goodCookies))
        failFsm.beginTargetLoad()
        assertEquals(AuthBrowserNavigation.FAIL_TARGET, failFsm.evaluateNavigation("https://evil.example/redir"))
        assertEquals(AuthBrowserPhase.TARGET_FAILED, failFsm.phase)

        // Same-host login path guard & Laravel/PHP session alternative
        val sameHostPolicy = WindowsSiteAuthPolicy(
            AuthBrowserRequest(
                siteId = "hanime1",
                loginUrl = "https://hanime1.me/login",
                targetUrl = "https://hanime1.me/",
                allowedHosts = setOf("hanime1.me"),
                requiredCookies = setOf("hanime1_session"),
                optionalCookies = setOf("laravel_session"),
            ),
        )
        val altCookies = mapOf("laravel_session" to "token_abc_123")
        assertTrue(sameHostPolicy.hasRequiredIdentity(altCookies))
        assertFalse(sameHostPolicy.shouldAutoAdvanceFromForum("https://hanime1.me/login", altCookies))
        assertTrue(sameHostPolicy.shouldAutoAdvanceFromForum("https://hanime1.me/", altCookies))
    }

    @Test
    fun isolatedAuthProfileAlwaysDeletesTempDirectoryOnSuccessAndError() = runTest {
        val root = Files.createTempDirectory("raven-wp34-auth-").toFile()
        try {
            val runtime = DesktopRuntime.open(DesktopPaths.fromRoot(root))
            runtime.use { rt ->
                val tempAuthBase = root.resolve("auth-sessions").toPath()
                val req = DesktopRuntime.defaultAuthRequest("ehentai")
                var capturedDir: File? = null

                val okPort = WindowsWebView2AuthPort(rt.bridge, tempAuthBase) { profile, fsm, r ->
                    val marker = profile.userDataDir.toFile().resolve("Cookies")
                    marker.writeText("temp-secret")
                    assertTrue(marker.isFile)
                    capturedDir = profile.userDataDir.toFile()
                    val parsed = fsm.policy.extractAllowedCookies(
                        listOf("ipb_member_id=77; ipb_pass_hash=0123456789abcdef0123"),
                    )
                    assertTrue(fsm.advanceToCopyIdentity(parsed))
                    fsm.beginTargetLoad()
                    assertTrue(fsm.markTargetReady(r.targetUrl))
                    fsm.beginVerification()
                    AuthBrowserResult.Succeeded(parsed, r.targetUrl)
                }
                val result = okPort.authenticate(req)
                assertTrue(result is AuthBrowserResult.Succeeded)
                assertNotNull(capturedDir)
                assertFalse(capturedDir!!.exists(), "Temp auth profile must be deleted on success")
                val sealed = rt.bridge.settingGetString("session_vault_ehentai")
                assertNotNull(sealed)
                assertFalse(sealed.contains("0123456789abcdef0123"), "Cookies must be encrypted via DPAPI")

                var failedDir: File? = null
                val throwingPort = WindowsWebView2AuthPort(rt.bridge, tempAuthBase) { profile, _, _ ->
                    val dir = profile.userDataDir.toFile()
                    failedDir = dir
                    dir.resolve("Cache").writeText("transient")
                    throw IllegalStateException("simulated crash")
                }
                assertFailsWith<IllegalStateException> { throwingPort.authenticate(req) }
                assertNotNull(failedDir)
                assertFalse(failedDir!!.exists(), "Temp auth profile must be deleted on error")
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun dragAndDropClassifiesAndImportsRealCbzAndVideoIntoBridge() = runTest {
        val root = Files.createTempDirectory("raven-wp34-drop-").toFile()
        try {
            val cbz = File(root, "chapter01.cbz")
            createMinimalCbz(cbz)
            val video = File(root, "episode01.mp4").apply { writeBytes(ByteArray(32)) }
            val ignored = File(root, "notes.txt").apply { writeText("ignore me") }

            val candidates = classifyDroppedFiles(listOf(cbz, video, ignored, root))
            assertEquals(2, candidates.size)
            assertEquals(DroppedMediaKind.CBZ_ARCHIVE, candidates[0].kind)
            assertEquals(DroppedMediaKind.VIDEO_FILE, candidates[1].kind)

            DesktopRuntime.open(DesktopPaths.fromRoot(root.resolve("app"))).use { rt ->
                val summary = importDroppedFiles(candidates, rt.bridge)
                assertEquals(2, summary.importedCount)
                assertEquals(0, summary.skippedCount)
                assertTrue(summary.errors.isEmpty())
                val hits = rt.bridge.searchLibrary("chapter01", 10)
                assertTrue(hits.any { it.title == "chapter01.cbz" && it.siteId == "local" })
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun desktopShortcutsAndBossKeyControllerWorkDeterministically() {
        assertEquals(DesktopShortcutAction.TAB_BROWSE, resolveDesktopShortcut(true, false, false, KeyEvent.VK_1))
        assertEquals(DesktopShortcutAction.TAB_LIBRARY, resolveDesktopShortcut(true, false, false, KeyEvent.VK_2))
        assertEquals(DesktopShortcutAction.TAB_DOWNLOADS, resolveDesktopShortcut(true, false, false, KeyEvent.VK_3))
        assertEquals(DesktopShortcutAction.TAB_SETTINGS, resolveDesktopShortcut(true, false, false, KeyEvent.VK_4))
        assertEquals(DesktopShortcutAction.TOGGLE_BOSS_KEY, resolveDesktopShortcut(true, true, false, KeyEvent.VK_B))
        assertEquals(DesktopShortcutAction.TOGGLE_BOSS_KEY, resolveDesktopShortcut(false, false, true, KeyEvent.VK_B))
        assertEquals(DesktopShortcutAction.TOGGLE_FULLSCREEN, resolveDesktopShortcut(false, false, false, KeyEvent.VK_F11))
        assertNull(resolveDesktopShortcut(false, false, false, KeyEvent.VK_A))

        val events = mutableListOf<Boolean>()
        val bossKey = BossKeyController { events += it }
        assertTrue(bossKey.toggle())
        assertTrue(bossKey.locked)
        bossKey.unlock()
        assertFalse(bossKey.locked)
        assertEquals(listOf(true, false), events)
    }

    @Test
    fun windowsRuntimeBootsDpapiVaultProxyAndWasmPlugins() = runTest {
        val root = Files.createTempDirectory("raven-wp34-rt-").toFile()
        try {
            DesktopRuntime.open(DesktopPaths.fromRoot(root)).use { rt ->
                rt.startServices(
                    listOf(
                        File("rust/target/wasm32-wasip2/release"),
                        File("../rust/target/wasm32-wasip2/release"),
                        File("../../rust/target/wasm32-wasip2/release"),
                    ),
                )
                assertTrue(rt.loadedPlugins.isNotEmpty(), "Expected at least one WASM plugin loaded")
                assertNotNull(rt.proxyPort, "Local media proxy should bind on loopback port")
                assertTrue(rt.proxyPort!! > 0)

                val sealed = rt.bridge.vaultSealUtf8("desktop-secret", "raven_test_aad")
                val opened = rt.bridge.vaultOpenUtf8(sealed, "raven_test_aad")
                assertEquals("desktop-secret", opened)
                assertTrue(rt.paths.dpapiKeyFile.isFile)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun windowsRuntimeLoadsAll40StagedWasmPluginsWhenAvailable() = runTest {
        val stagedDir = listOf(
            File("shared/core-bridge/build/generated/wasm-plugins/v2-plugins"),
            File("../shared/core-bridge/build/generated/wasm-plugins/v2-plugins"),
            File("../../shared/core-bridge/build/generated/wasm-plugins/v2-plugins"),
        ).firstOrNull { it.isDirectory }
        if (stagedDir == null) return@runTest

        val root = Files.createTempDirectory("raven-40plugins-rt-").toFile()
        try {
            DesktopRuntime.open(DesktopPaths.fromRoot(root)).use { rt ->
                val loaded = DesktopRuntime.loadAvailablePlugins(rt.bridge, listOf(stagedDir))
                assertEquals(40, loaded.size, "Expected all 40 staged WASM plugins loaded on Windows")
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun createMinimalCbz(target: File) {
        // Minimal valid 1x1 PNG header + chunks
        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
            0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(), 0x89.toByte(),
            0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41, 0x54,
            0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01,
            0x0D, 0x0A, 0x2D, 0xB4.toByte(),
            0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44,
            0xAE.toByte(), 0x42, 0x60, 0x82.toByte(),
        )
        ZipOutputStream(target.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("001.png"))
            zos.write(pngBytes)
            zos.closeEntry()
        }
    }
}
