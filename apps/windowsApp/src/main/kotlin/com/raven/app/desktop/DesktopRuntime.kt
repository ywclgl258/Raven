package com.raven.app.desktop

import coil3.ImageLoader
import coil3.PlatformContext
import com.raven.app.desktop.player.WindowsLibMpvPlayerPort
import com.raven.app.shared.bridge.PluginSummaryModel
import com.raven.app.shared.bridge.RavenCoreBridge
import com.raven.app.shared.bridge.port.AuthBrowserRequest
import com.raven.app.shared.bridge.port.WindowsDpapiVaultPort
import com.raven.app.shared.browse.image.BridgeImagePostProcessor
import com.raven.app.shared.browse.image.RavenImageBytesLoader
import com.raven.app.shared.browse.image.buildRavenImageLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path

private val PILOT_PLUGIN_IDS = listOf("hanime1", "ehentai", "jmcomic", "asmr100", "linovelib")

/** Resolved Windows runtime directories under `%LOCALAPPDATA%\Raven\` (or custom test root). */
data class DesktopPaths(
    val rootDir: File,
    val dbFile: File,
    val dpapiKeyFile: File,
) {
    companion object {
        fun resolveDefault(): DesktopPaths {
            val base = System.getenv("LOCALAPPDATA")
                ?.takeIf { it.isNotBlank() }
                ?.let { File(it, "Raven") }
                ?: File(System.getProperty("java.io.tmpdir"), "Raven")
            base.mkdirs()
            return DesktopPaths(
                rootDir = base,
                dbFile = File(base, "raven.db"),
                dpapiKeyFile = File(base, "vault.dpapi"),
            )
        }

        fun fromRoot(rootDir: File): DesktopPaths {
            rootDir.mkdirs()
            return DesktopPaths(
                rootDir = rootDir,
                dbFile = File(rootDir, "raven.db"),
                dpapiKeyFile = File(rootDir, "vault.dpapi"),
            )
        }
    }
}

/**
 * Desktop runtime container owning [RavenCoreBridge] (DPAPI vault), local HTTP media proxy,
 * bundled/workspace WASM pilot plugins, and Coil 3 `<siteId>|<url>` [ImageLoader].
 */
class DesktopRuntime(
    val paths: DesktopPaths,
    val bridge: RavenCoreBridge,
    val imageLoader: ImageLoader,
    val playerPort: WindowsLibMpvPlayerPort = WindowsLibMpvPlayerPort(),
) : AutoCloseable {
    var proxyPort: Int? = null
        private set

    var loadedPlugins: List<PluginSummaryModel> = emptyList()
        private set

    suspend fun startServices(pluginSearchDirs: List<File> = defaultPluginSearchDirs()) {
        loadedPlugins = loadAvailablePlugins(bridge, pluginSearchDirs)
        val status = bridge.startMediaProxy()
        proxyPort = if (status.running) status.port else null
    }

    override fun close() {
        playerPort.close()
        bridge.close()
    }

    companion object {
        fun open(paths: DesktopPaths = DesktopPaths.resolveDefault()): DesktopRuntime {
            val vaultPort = WindowsDpapiVaultPort(paths.dpapiKeyFile.toPath())
            val bridge = RavenCoreBridge.open(paths.dbFile.absolutePath, vaultPort)
            val httpClient = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
            val bytesLoader = RavenImageBytesLoader { request ->
                withContext(Dispatchers.IO) {
                    val builder = HttpRequest.newBuilder(URI.create(request.url)).GET()
                    request.headers.forEach { (k, v) -> builder.header(k, v) }
                    httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray()).body()
                }
            }
            val imageLoader = buildRavenImageLoader(
                context = PlatformContext.INSTANCE,
                loader = bytesLoader,
                postProcessor = BridgeImagePostProcessor(bridge),
            )
            return DesktopRuntime(paths = paths, bridge = bridge, imageLoader = imageLoader)
        }

        fun defaultPluginSearchDirs(): List<File> = listOf(
            File("plugins"),
            File("rust/target/wasm32-wasip2/release"),
            File("../rust/target/wasm32-wasip2/release"),
        )

        suspend fun loadAvailablePlugins(
            bridge: RavenCoreBridge,
            searchDirs: List<File>,
        ): List<PluginSummaryModel> = withContext(Dispatchers.IO) {
            val loadedIds = bridge.listPlugins().mapTo(mutableSetOf()) { it.id }
            for (siteId in PILOT_PLUGIN_IDS) {
                if (siteId in loadedIds) continue
                val wasmFile = searchDirs
                    .map { File(it, "$siteId.wasm") }
                    .firstOrNull { it.isFile }
                    ?: continue
                try {
                    bridge.loadWasmPlugin(wasmFile.readBytes())
                    loadedIds += siteId
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    System.err.println("Failed to load plugin $siteId from ${wasmFile.absolutePath}: ${e.message}")
                }
            }
            if (loadedIds.isEmpty()) {
                val fallback = Thread.currentThread().contextClassLoader
                    ?.getResourceAsStream("sample_echo.wasm")
                if (fallback != null) {
                    runCatching { bridge.loadWasmPlugin(fallback.use { it.readBytes() }) }
                }
            }
            bridge.listPlugins()
        }

        fun defaultAuthRequest(siteId: String): AuthBrowserRequest = AuthBrowserRequest(
            siteId = siteId,
            loginUrl = "https://forums.e-hentai.org/index.php?act=Login",
            targetUrl = "https://e-hentai.org/",
            allowedHosts = setOf("forums.e-hentai.org", "e-hentai.org", "exhentai.org", "challenges.cloudflare.com"),
            requiredCookies = setOf("ipb_member_id", "ipb_pass_hash"),
            optionalCookies = setOf("igneous", "sk"),
        )
    }
}

internal fun resolveTempAuthRoot(): Path =
    Path.of(System.getProperty("java.io.tmpdir"), "raven-auth")
