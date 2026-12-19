package com.raven.app.shared.bridge

import java.nio.file.Files
import java.security.MessageDigest
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class RavenCoreBridgeTest {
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

                val loaded = bridge.loadWasmPlugin(wasmBytes)
                assertEquals("sample-echo", loaded.id)
                assertEquals("COMIC", loaded.primaryKind)
                assertEquals(1, bridge.listPlugins().size)
                assertEquals(1, bridge.healthCheck().loadedPluginCount)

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
