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
import com.raven.app.shared.browse.model.BrowseMediaKind
import com.raven.app.shared.browse.model.BrowseSiteTab
import com.raven.app.shared.ui.RavenLazyPluginCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path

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
    private val pluginLoadMutex = Mutex()
    private var pluginFilesById: Map<String, File> = emptyMap()

    var proxyPort: Int? = null
        private set

    var loadedPlugins: List<PluginSummaryModel> = emptyList()
        private set

    suspend fun startServices(pluginSearchDirs: List<File> = defaultPluginSearchDirs()) {
        loadedPlugins = loadAvailablePlugins(bridge, pluginSearchDirs)
        val status = bridge.startMediaProxy()
        proxyPort = if (status.running) status.port else null
    }

    suspend fun startServicesLazy(pluginSearchDirs: List<File> = defaultPluginSearchDirs()) {
        pluginFilesById = discoverPluginFiles(pluginSearchDirs)
        val status = bridge.startMediaProxy()
        proxyPort = if (status.running) status.port else null
    }

    fun discoveredPluginCount(): Int = pluginFilesById.size.coerceAtLeast(loadedPlugins.size)

    fun buildLazyPluginCatalog(): RavenLazyPluginCatalog = RavenLazyPluginCatalog(
        sites = pluginFilesById.keys.sorted().map { id ->
            BrowseSiteTab(id = id, name = id, primaryKind = BrowseMediaKind.COMIC)
        },
        ensureLoaded = ::ensurePluginLoaded,
    )

    suspend fun ensurePluginLoaded(siteId: String) = pluginLoadMutex.withLock {
        if (bridge.listPlugins().any { it.id == siteId }) return@withLock
        val wasmFile = pluginFilesById[siteId] ?: return@withLock
        withContext(Dispatchers.IO) {
            try {
                bridge.loadWasmPlugin(wasmFile.readBytes())
                loadedPlugins = bridge.listPlugins()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("Failed to lazy-load plugin $siteId from ${wasmFile.absolutePath}: ${e.message}")
            }
        }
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
            File("shared/core-bridge/build/generated/wasm-plugins/v2-plugins"),
            File("../shared/core-bridge/build/generated/wasm-plugins/v2-plugins"),
            File("rust/target/wasm32-wasip2/release"),
            File("../rust/target/wasm32-wasip2/release"),
        )

        fun discoverPluginFiles(searchDirs: List<File>): Map<String, File> {
            val found = linkedMapOf<String, File>()
            for (dir in searchDirs) {
                if (!dir.isDirectory) continue
                dir.listFiles { file -> file.isFile && file.extension == "wasm" }
                    ?.sortedBy(File::getName)
                    ?.forEach { file -> found.putIfAbsent(file.nameWithoutExtension, file) }
            }
            return found
        }

        suspend fun loadAvailablePlugins(
            bridge: RavenCoreBridge,
            searchDirs: List<File>,
        ): List<PluginSummaryModel> = withContext(Dispatchers.IO) {
            val loadedIds = bridge.listPlugins().mapTo(mutableSetOf()) { it.id }
            for (dir in searchDirs) {
                if (!dir.isDirectory) continue
                val wasmFiles = dir.listFiles { file -> file.isFile && file.extension == "wasm" }
                    ?.sortedBy(File::getName)
                    .orEmpty()
                for (wasmFile in wasmFiles) {
                    val siteId = wasmFile.nameWithoutExtension
                    if (siteId in loadedIds) continue
                    try {
                        bridge.loadWasmPlugin(wasmFile.readBytes())
                        loadedIds += siteId
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        System.err.println("Failed to load plugin $siteId from ${wasmFile.absolutePath}: ${e.message}")
                    }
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
