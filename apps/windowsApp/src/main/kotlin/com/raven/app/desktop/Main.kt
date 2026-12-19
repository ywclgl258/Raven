package com.raven.app.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.ui.RavenPhase0Shell
import java.io.File

private fun resolvePhase0DbPath(): String {
    val baseDir = System.getenv("LOCALAPPDATA")
        ?.takeIf { it.isNotBlank() }
        ?.let { File(it, "Raven") }
        ?: File(System.getProperty("java.io.tmpdir"), "Raven")
    baseDir.mkdirs()
    return File(baseDir, "phase0.db").absolutePath
}

fun main() = application {
    val bridge = remember { RavenCoreBridge.open(resolvePhase0DbPath()) }

    LaunchedEffect(bridge) {
        val stream = Thread.currentThread().contextClassLoader
            ?.getResourceAsStream("sample_echo.wasm")
        if (stream != null) {
            val bytes = stream.use { it.readBytes() }
            bridge.loadWasmPlugin(bytes)
        }
    }

    Window(
        onCloseRequest = {
            bridge.close()
            exitApplication()
        },
        title = "Raven Desktop — Phase 0",
        state = rememberWindowState(width = 960.dp, height = 640.dp),
    ) {
        RavenPhase0Shell(bridge = bridge)
    }
}
