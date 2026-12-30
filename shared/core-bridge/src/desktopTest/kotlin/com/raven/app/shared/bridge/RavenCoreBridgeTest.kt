package com.raven.app.shared.bridge

import java.nio.file.Files
import java.security.MessageDigest
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import uniffi.raven_core.CoreFfiException

class RavenCoreBridgeTest {
    @Test
    fun linkedDirectoryIsPortableAndRemovalLeavesOriginalFiles() = runBlocking {
        val root = Files.createTempDirectory("raven-source").toFile()
        val book = root.resolve("LinkedRaven").apply { check(mkdir()) }
        val db = root.resolve("db").absolutePath
        try {
            book.resolve("10.png").writeBytes(pixel + byteArrayOf(0))
            book.resolve("2.png").writeBytes(pixel)
            val record = RavenCoreBridge.open(db).use { bridge ->
                val item = bridge.importLocalBook(book.absolutePath)
                assertEquals("ravenlocal://${item.targetId}", item.url)
                assertEquals(64, item.targetId.length)
                assertEquals(item, bridge.importLocalBook(book.absolutePath))
                assertEquals(item, bridge.listFavorites().single())
                assertTrue(bridge.searchLibrary("LinkedRaven", 10).single().url.isEmpty())
                assertFailsWith<CoreFfiException> { bridge.importLocalBook("content://unknown/document/book") }
                item
            }
            RavenCoreBridge.open(db).use { bridge ->
                bridge.openFavorite(record.siteId, record.kind, record.targetId).use { work ->
                    val pages = checkNotNull(work.book)
                    assertTrue(pages.readPage(0).contentEquals(pixel))
                    bridge.deleteFavorite(record.siteId, record.kind, record.targetId)
                    assertFailsWith<CoreFfiException> { pages.readPage(1) }
                }
                assertTrue(bridge.listFavorites().isEmpty())
                assertTrue(book.resolve("2.png").readBytes().contentEquals(pixel))
            }
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun readerProgressSurvivesReopen() = runBlocking {
        val root = Files.createTempDirectory("raven-reader").toFile()
        try {
            verifyReaderProgress(root)
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun collectionsRemainConsistentAfterReopen() {
        val root = Files.createTempDirectory("raven-collections").toFile()
        try {
            val db = root.resolve("collections.db")
            verifyLibraryCollections { RavenCoreBridge.open(db.absolutePath) }
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun storedWorksOpenWithoutLivePlugins() {
        val root = Files.createTempDirectory("raven-offline").toFile()
        try {
            verifyLibraryOpening(
                root,
                checkFrame = { uri -> assertTrue(java.io.File(java.net.URI(uri)).length() > 0) },
                checkPage = { bytes -> assertEquals(1, javax.imageio.ImageIO.read(bytes.inputStream()).width) },
            )
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun bundledPluginsExecuteInManifestOrder() = runBlocking {
        fun asset(name: String) = checkNotNull(RavenCoreBridgeTest::class.java.getResourceAsStream("/v2-plugins/$name"))
        val catalog = BundledWasm.readCatalog(asset("manifest.sha256"))
        RavenCoreBridge.open(":memory:").use { bridge ->
            verifyBundledPlugins(bridge, catalog, ::asset) { println("ravenPlugin=$it") }
        }
    }

    @Test
    fun bridge_db_kv_and_wasm_plugin_roundtrip() = runTest {
        val dbFile = Files.createTempFile("raven_p0_bridge_", ".db")
        val dbPath = dbFile.toAbsolutePath().toString()
        try {
            RavenCoreBridge.open(dbPath).use { bridge ->
                val health = bridge.healthCheck()
                assertTrue(health.sqliteVersion.isNotBlank(), "SQLite version should not be blank")
                assertEquals("x86_64", health.targetArch)

                bridge.kvPut("phase0_key", "rust_sqlite_ok")
                assertEquals("rust_sqlite_ok", bridge.kvGet("phase0_key"))
            }

            RavenCoreBridge.open(dbPath).use { bridge ->
                assertEquals("rust_sqlite_ok", bridge.kvGet("phase0_key"))

                val wasmStream = requireNotNull(
                    javaClass.classLoader?.getResourceAsStream("sample_echo.wasm"),
                ) { "sample_echo.wasm must be on desktopTest classpath" }
                val wasmBytes = wasmStream.use { it.readBytes() }

                val digest = MessageDigest.getInstance("SHA-256").digest(wasmBytes).toHexString()
                val wrongCatalog = "$digest  other.wasm  ${wasmBytes.size}  COMIC"
                val wrongEntry = BundledWasm.readCatalog(wrongCatalog.byteInputStream()).getValue("other")
                assertFailsWith<CoreFfiException.Plugin> {
                    wrongEntry.load(bridge, wasmBytes.inputStream())
                }
                assertTrue(bridge.listPlugins().isEmpty())
                assertFailsWith<CoreFfiException.Plugin> {
                    bridge.loadWasmPlugin(wasmBytes, expectedId = "sample-echo", expectedKind = "VIDEO")
                }
                assertEquals(0, bridge.healthCheck().loadedPluginCount)

                val loaded = bridge.loadWasmPlugin(wasmBytes, expectedId = "sample-echo", expectedKind = "COMIC")
                assertEquals("sample-echo", loaded.id)
                assertEquals("COMIC", loaded.primaryKind)
                assertEquals(1, bridge.listPlugins().size)
                assertEquals(1, bridge.healthCheck().loadedPluginCount)
                assertFailsWith<CoreFfiException.Plugin> {
                    wrongEntry.load(bridge, wasmBytes.inputStream())
                }
                assertEquals(listOf(loaded), bridge.listPlugins())

                val input = "https://Example.COM/a#frag"
                val expectedNorm = "https://example.com/a"
                val expectedHash = MessageDigest.getInstance("SHA-256")
                    .digest(expectedNorm.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }

                val reply = bridge.pingPlugin("sample-echo", input)
                assertEquals("echo|$expectedNorm|$expectedHash", reply)
            }
        } finally {
            dbFile.deleteIfExists()
            dbFile.resolveSibling("${dbFile.fileName}-wal").deleteIfExists()
            dbFile.resolveSibling("${dbFile.fileName}-shm").deleteIfExists()
        }
    }
}
