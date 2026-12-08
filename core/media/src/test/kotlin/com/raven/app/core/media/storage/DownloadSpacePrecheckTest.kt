package com.raven.app.core.media.storage

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Regression tests for the pre-download free-space gate. The manager is built with an injected
 * private root and an injected [StorageRootManager] space provider, so both the success and
 * failure paths are deterministic on the JVM (no real disk-size dependence).
 */
class DownloadSpacePrecheckTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun manager(
        availableBytes: Long,
        root: File = tempFolder.newFolder("root"),
    ) = StorageRootManager(
        context = null,
        settingsDataStore = null,
        privateRootOverride = root,
        downloadSpaceProvider = { availableBytes },
    )

    @Test
    fun `available space comes from the injected provider`() {
        assertEquals(123_456L, manager(123_456L).availableDownloadSpace())
    }

    @Test
    fun `precheck passes at the available size and fails above it with a clear message`() {
        val manager = manager(64L * 1024L * 1024L)

        manager.requireDownloadSpace(minBytes = 64L * 1024L * 1024L)

        val error = assertThrows(IllegalStateException::class.java) {
            manager.requireDownloadSpace(minBytes = 64L * 1024L * 1024L + 1)
        }
        assertTrue(error.message.orEmpty().contains("可用存储空间不足"))
        assertTrue(error.message.orEmpty().contains("至少需要"))
    }

    @Test
    fun `empty volume is rejected before any file write`() {
        val root = tempFolder.newFolder("empty")
        val manager = manager(availableBytes = 0L, root = root)

        assertThrows(IllegalStateException::class.java) {
            manager.requireDownloadSpace()
        }
        assertTrue("precheck must fail before creating files", root.listFiles().isNullOrEmpty())
    }

    @Test
    fun `precheck is blocked while the storage root is migrating`() {
        val manager = manager(Long.MAX_VALUE)

        manager.beginMigration()

        val error = assertThrows(IllegalStateException::class.java) {
            manager.requireDownloadSpace(minBytes = 0L)
        }
        assertTrue(error.message.orEmpty().contains("迁移中"))

        manager.endMigration()
        manager.requireDownloadSpace(minBytes = 0L)
    }

    @Test
    fun `default reserve is 64 MiB`() {
        assertEquals(64L * 1024L * 1024L, StorageRootManager.DOWNLOAD_SPACE_RESERVE_BYTES)
    }
}
