package com.raven.app.shared.settings

import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.bridge.port.FileSystemPort
import com.raven.app.shared.bridge.port.WindowsDpapiVaultPort
import com.raven.app.shared.designsystem.theme.RavenThemeMode
import com.raven.app.shared.settings.data.BridgeSettingsGateway
import com.raven.app.shared.settings.model.LanSyncPhase
import com.raven.app.shared.settings.model.SettingsKeys
import com.raven.app.shared.settings.model.StorageRootMode
import com.raven.app.shared.settings.state.SettingsStateHolder
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class SettingsFeatureTest {
    @Test
    fun typed_settings_persist_and_incognito_toggles_work(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("raven_settings_general_")
        val dbFile = tempDir.resolve("raven.db")
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            RavenCoreBridge.open(dbFile.toString()).use { bridge ->
                val gateway = BridgeSettingsGateway(bridge, FakeFileSystemPort(), Dispatchers.IO)
                val holder = SettingsStateHolder(gateway, scope1)
                withTimeout(5_000) { holder.state.first { !it.isLoading } }

                holder.setThemeMode(RavenThemeMode.LIGHT)
                holder.setReduceMotion(true)
                holder.setReduceTransparency(true)
                holder.setDefaultSiteId("hanime1")
                holder.setAutoScrollSpeedDp(96f)
                holder.setSiteIncognito("hanime1", true)
                holder.setGlobalIncognito(true)

                withTimeout(5_000) {
                    holder.state.first {
                        it.general.themeMode == RavenThemeMode.LIGHT &&
                            it.general.reduceMotion &&
                            it.general.reduceTransparency &&
                            it.general.defaultSiteId == "hanime1" &&
                            it.general.autoScrollSpeedDp == 96f &&
                            it.privacy.globalIncognito &&
                            "hanime1" in it.privacy.siteIncognitoIds
                    }
                }
                assertTrue(bridge.isIncognito("hanime1"))
                assertTrue(bridge.isIncognito("ehentai"))

                // Reload in a fresh StateHolder to verify SQLite persistence.
                val reloaded = SettingsStateHolder(gateway, scope2)
                val state = withTimeout(5_000) { reloaded.state.first { !it.isLoading } }
                assertEquals(RavenThemeMode.LIGHT, state.general.themeMode)
                assertTrue(state.general.reduceMotion)
                assertEquals("hanime1", state.general.defaultSiteId)
                assertEquals(96f, state.general.autoScrollSpeedDp)
                assertTrue(state.privacy.globalIncognito)
                assertTrue("hanime1" in state.privacy.siteIncognitoIds)
            }
        } finally {
            scope1.cancel()
            scope2.cancel()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun pin_v2_hash_verify_never_retains_plaintext_pin(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("raven_settings_pin_")
        val dbFile = tempDir.resolve("raven.db")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            RavenCoreBridge.open(dbFile.toString()).use { bridge ->
                val gateway = BridgeSettingsGateway(bridge, FakeFileSystemPort(), Dispatchers.IO)
                val holder = SettingsStateHolder(gateway, scope)
                withTimeout(5_000) { holder.state.first { !it.isLoading } }

                val secretPin = "739154"
                holder.configurePin(secretPin)
                val afterSet = withTimeout(5_000) {
                    holder.state.first { it.privacy.pinConfigured }
                }
                assertFalse(afterSet.toString().contains(secretPin))
                val storedRecord = bridge.settingGetString(SettingsKeys.PIN_RECORD_JSON)
                assertNotNull(storedRecord)
                assertFalse(storedRecord.contains(secretPin))

                holder.verifyPin(secretPin)
                val ok = withTimeout(5_000) {
                    holder.state.first { it.privacy.pinLockStatusMessage == "PIN 校验通过" }
                }
                assertFalse(ok.toString().contains(secretPin))

                holder.verifyPin("000000")
                withTimeout(5_000) {
                    holder.state.first { it.privacy.pinLockStatusMessage == "PIN 不正确" }
                }
            }
        } finally {
            scope.cancel()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun rvnbk02_backup_roundtrip_and_webdav_vault_sealing(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("raven_settings_crypto_")
        val dbFile = tempDir.resolve("raven.db")
        val keyFile = tempDir.resolve("master.dpapi")
        val backupPath = tempDir.resolve("export.rvnbk").toString()
        val fs = FakeFileSystemPort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            RavenCoreBridge.open(dbFile.toString(), WindowsDpapiVaultPort(keyFile)).use { bridge ->
                val gateway = BridgeSettingsGateway(bridge, fs, Dispatchers.IO)
                val holder = SettingsStateHolder(gateway, scope)
                withTimeout(5_000) { holder.state.first { !it.isLoading } }

                val passphrase = "correct-horse-battery-staple"
                val payload = """{"favorites":2,"shelves":1,"schema":21}"""
                holder.exportBackup(passphrase, payload, explicitPath = backupPath)
                val exported = withTimeout(5_000) {
                    holder.state.first { it.backup.lastExportPath == backupPath }
                }
                assertFalse(exported.toString().contains(passphrase))
                assertTrue(fs.files.containsKey(backupPath))

                holder.importBackup(passphrase, explicitPath = backupPath)
                val imported = withTimeout(5_000) {
                    holder.state.first { it.backup.lastImportCount == 3 }
                }
                assertFalse(imported.toString().contains(passphrase))

                val webDavSecret = UUID.randomUUID().toString()
                holder.saveWebDavConfig("https://dav.example.test/raven", "raven-user", webDavSecret)
                val savedDav = withTimeout(5_000) {
                    holder.state.first { it.webDav.hasSavedSecret }
                }
                assertFalse(savedDav.toString().contains(webDavSecret))
                val sealed = bridge.settingGetString(SettingsKeys.WEBDAV_SECRET_SEALED)
                assertNotNull(sealed)
                assertFalse(sealed.contains(webDavSecret))
                assertEquals(webDavSecret, bridge.vaultOpenUtf8(sealed, SettingsKeys.WEBDAV_VAULT_AAD))
                assertFailsWith<Exception> {
                    bridge.vaultOpenUtf8(sealed, "wrong_aad")
                }
            }
        } finally {
            scope.cancel()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun lan_sync_fsm_and_storage_migration_sha256_summary(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("raven_settings_sync_")
        val dbFile = tempDir.resolve("raven.db")
        val privateRoot = tempDir.resolve("private")
        val sharedRoot = tempDir.resolve("shared")
        Files.createDirectories(privateRoot.resolve("gallery-downloads/ehentai/book1"))
        privateRoot.resolve("gallery-downloads/ehentai/book1/page1.txt").writeText("raven-v2-page-1")
        privateRoot.resolve("gallery-downloads/ehentai/book1/complete").writeText("ok")
        Files.createDirectories(sharedRoot)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            RavenCoreBridge.open(dbFile.toString()).use { bridge ->
                val gateway = BridgeSettingsGateway(bridge, FakeFileSystemPort(), Dispatchers.IO)
                val holder = SettingsStateHolder(gateway, scope)
                withTimeout(5_000) { holder.state.first { !it.isLoading } }

                assertEquals(LanSyncPhase.IDLE, holder.state.value.lanSync.phase)
                holder.beginLanTransfer()
                assertEquals(LanSyncPhase.ERROR, holder.state.value.lanSync.phase)

                holder.resetLanSync()
                assertEquals(LanSyncPhase.IDLE, holder.state.value.lanSync.phase)
                holder.startLanPairing("PC-Workstation", "4821")
                assertEquals(LanSyncPhase.PAIRING, holder.state.value.lanSync.phase)
                holder.beginLanTransfer()
                assertEquals(LanSyncPhase.TRANSFERRING, holder.state.value.lanSync.phase)
                holder.updateLanProgress(0.65f)
                assertEquals(0.65f, holder.state.value.lanSync.progress)
                holder.completeLanSync()
                assertEquals(LanSyncPhase.COMPLETED, holder.state.value.lanSync.phase)
                assertEquals(1f, holder.state.value.lanSync.progress)

                holder.migratePrivateToShared(privateRoot.toString(), sharedRoot.toString())
                val migrated = withTimeout(5_000) {
                    holder.state.first { it.storage.lastMigration != null }
                }
                val summary = assertNotNull(migrated.storage.lastMigration)
                assertTrue(summary.verifiedSha256)
                assertTrue(summary.copiedFiles >= 1L)
                assertEquals(StorageRootMode.SHARED, migrated.storage.activeRoot)
            }
        } finally {
            scope.cancel()
            tempDir.toFile().deleteRecursively()
        }
    }

    private class FakeFileSystemPort : FileSystemPort {
        val files = linkedMapOf<String, ByteArray>()

        override suspend fun pickOpenFile(title: String, extensions: List<String>): String? = files.keys.firstOrNull()
        override suspend fun pickSaveFile(title: String, suggestedName: String, extension: String): String? =
            "$suggestedName.$extension"
        override suspend fun readBytes(path: String): ByteArray = files[path] ?: error("Missing fake file: $path")
        override suspend fun writeBytes(path: String, bytes: ByteArray) { files[path] = bytes }
        override fun revealInFileManager(path: String): Boolean = true
    }
}
