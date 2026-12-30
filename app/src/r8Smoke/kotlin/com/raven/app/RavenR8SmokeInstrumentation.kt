package com.raven.app

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.Bundle
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.navigation.toRoute
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.decode.DataSource
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Size
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.sitespi.AccountReadPlugin.Companion.baseClassLoader
import dalvik.system.DexClassLoader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.SocketAddress
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.core.context.GlobalContext

class RavenR8SmokeInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        // Instrumentation starts on its own thread while the main thread binds the application.
        waitForIdleSync()
        val checks = listOf(
            "site_base" to ::checkSiteBase,
            "typed_route" to ::checkTypedRoute,
            "portable_backup" to ::checkPortableBackup,
            "coil_loopback" to ::checkCoilLoopback,
            "rust_favorite" to ::checkFavoriteQuery,
        )
        val report = StringBuilder("\n")
        var failed = 0
        for ((name, smokeCheck) in checks) {
            try {
                smokeCheck()
                report.appendLine("PASS $name")
            } catch (failure: Throwable) {
                failed++
                report.appendLine("FAIL $name")
                report.appendLine(failure.stackTraceToString())
            }
        }
        report.appendLine("RAVEN_R8_SMOKE passed=${checks.size - failed} failed=$failed")

        val result = Bundle().apply {
            putString(REPORT_KEY_STREAMRESULT, report.toString())
            putInt("smoke_count", checks.size)
            putInt("smoke_failed_count", failed)
        }
        finish(if (failed == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }

    private fun checkSiteBase() = runBlocking {
        val koin = GlobalContext.get()
        val sites = koin.get<SiteBootstrap>()
        val state = withTimeout(60_000) { sites.state.first { it != SiteStartup.LOADING } }
        check(state == SiteStartup.READY) { "Site startup ended in $state. Check the pinned site base cache." }
        val registry = koin.get<com.raven.app.core.sitespi.SiteRegistry>()
        check(registry.builtIns.map { it.id } == SiteId.ALL_LIVE + SiteId.FROZEN)
        for (id in SiteId.FROZEN) {
            val record = checkNotNull(registry.record(id)) { "Missing frozen record reader for ${id.value}" }
            check(record.id == id && registry.get(id) == null && registry.allPlugins().none { it.id == id })
            check(registry.findForHost(record.descriptor.defaultHost)?.id != id)
        }
        val loader = registry.builtIns.first().baseClassLoader
        check(loader is DexClassLoader && loader !== targetContext.classLoader) { "Expected a separate site DEX" }
        registry.builtIns.forEach {
            check(it.baseClassLoader === loader) { "Unexpected site loader for ${it.id.value}" }
            check(it.descriptor.displayName.isNotBlank())
            check(it.feedSource != null)
            it.authProvider.currentAuthState()
            it.linkResolver?.canHandle(it.descriptor.baseUrl)
            it.hostRouter
            it.mediaTransportHook
            it.imageUnscrambler
        }
    }

    private fun checkTypedRoute() = runBlocking(Dispatchers.Main) {
        val route = RavenRoute.Settings(section = "privacy", diagnosticsSiteId = SiteId.NHENTAI.value)
        val intent = MainActivityIntentContract.createNavigateIntent(targetContext, route)
        val fromIntent = MainActivityIntentContract.parseNavigateRoute(intent)
        check(fromIntent is RavenRoute.Settings && fromIntent == route) {
            "Settings route arguments were lost in the navigation intent"
        }

        val controller = NavHostController(targetContext)
        controller.navigatorProvider.addNavigator(ComposeNavigator())
        controller.graph = controller.createGraph(startDestination = RavenRoute.Home) {
            composable<RavenRoute.Home> {}
            composable<RavenRoute.Settings> {}
        }
        controller.navigate(fromIntent)
        val entry = checkNotNull(controller.currentBackStackEntry) { "Settings back stack entry is missing" }
        check(entry.toRoute<RavenRoute.Settings>() == route) { "Settings back stack arguments differ from the fixture" }
    }

    private fun checkPortableBackup() {
        val fixture = RavenBackupPayload(
            exportedAt = 1_730_000_000_000L,
            appVersion = "0.9.12",
            favorites = listOf(
                FavoriteItem(
                    siteId = SiteId.NHENTAI,
                    targetId = "42",
                    kind = FavoriteKind.COMIC,
                    title = "备份测试",
                    url = "/g/42/",
                    addedAt = 1_729_999_000_000L,
                ),
            ),
            siteLanguages = mapOf(SiteId.NHENTAI to ComicLanguage.JAPANESE),
        )
        val codec = GlobalContext.get().get<BackupCodec>()
        val fixturePassphrase = "Raven smoke fixture".toCharArray()
        val encoded = codec.encode(fixture, fixturePassphrase, registryOverride = null)
        val magic = BackupCodec.RAVEN_V2_MAGIC_BYTES
        check(magic.contentEquals(encoded.copyOf(magic.size))) { "Native backup header differs from RVNBK02" }
        val decoded = codec.decode(encoded, fixturePassphrase, registryOverride = null)
        check(decoded.payload == fixture) { "Decoded backup differs from the nested fixture" }
    }

    private fun checkCoilLoopback() {
        val systemProxy = ProxySelector.getDefault()
        // Keep the fixture self-contained even when the emulator uses a global HTTP proxy.
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> =
                if (uri.host == LOOPBACK_HOST) listOf(Proxy.NO_PROXY)
                else systemProxy?.select(uri) ?: listOf(Proxy.NO_PROXY)

            override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) {
                systemProxy?.connectFailed(uri, address, error)
            }
        })
        try {
            fetchLoopbackImage()
        } finally {
            ProxySelector.setDefault(systemProxy)
        }
    }

    private fun fetchLoopbackImage() = runBlocking {
        val appContext = targetContext.applicationContext
        val loader = SingletonImageLoader.get(appContext)
        check(loader === GlobalContext.get().get<ImageLoader>()) { "Coil must use Raven's injected ImageLoader" }
        val png = samplePng()

        ServerSocket(0, 1, InetAddress.getByName(LOOPBACK_HOST)).use { server ->
            server.soTimeout = SOCKET_TIMEOUT_MS
            val received = async(Dispatchers.IO) { servePng(server, png) }
            val request = ImageRequest.Builder(appContext)
                .data("http://$LOOPBACK_HOST:${server.localPort}$IMAGE_PATH")
                .size(Size.ORIGINAL)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()

            val result = withTimeout(CHECK_TIMEOUT_MS) { loader.execute(request) }
            if (result is ErrorResult) {
                throw IllegalStateException("App Coil failed to fetch and decode the loopback PNG", result.throwable)
            }
            check(result is SuccessResult && result.dataSource == DataSource.NETWORK) {
                "Expected a successful Coil result from the network"
            }
            check(result.image.width == IMAGE_WIDTH && result.image.height == IMAGE_HEIGHT) {
                "Unexpected PNG dimensions ${result.image.width}x${result.image.height}"
            }
            val requestLine = received.await()
            check(requestLine == "GET $IMAGE_PATH HTTP/1.1") { "Unexpected loopback request $requestLine" }
        }
    }

    private fun checkFavoriteQuery() = runBlocking {
        val runner = GlobalContext.get().get<DatabaseTransactionRunner>()
        check(runner is RustConnectionTransactionRunner)
        val favorites = FavoriteRepository(transactionRunner = runner)
        val unusedId = "r8-smoke-${UUID.randomUUID()}"
        val exists = withTimeout(CHECK_TIMEOUT_MS) {
            favorites.isFavorite(SiteId.NHENTAI, FavoriteKind.COMIC, unusedId)
        }
        check(!exists) { "Library returned a favorite for a fresh synthetic ID" }
    }

    private fun samplePng(): ByteArray {
        val bitmap = Bitmap.createBitmap(IMAGE_WIDTH, IMAGE_HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            val output = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Could not create the PNG fixture" }
            return output.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private fun servePng(server: ServerSocket, png: ByteArray): String? = server.accept().use { socket ->
        socket.soTimeout = SOCKET_TIMEOUT_MS
        val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
        val requestLine = input.readLine()
        while (!input.readLine().isNullOrEmpty()) {
            // Consume request headers before sending the response.
        }
        val headers = "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\n" +
            "Content-Length: ${png.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(headers.toByteArray(Charsets.US_ASCII))
            write(png)
            flush()
        }
        requestLine
    }

    private companion object {
        const val CHECK_TIMEOUT_MS = 15_000L
        const val SOCKET_TIMEOUT_MS = 10_000
        const val LOOPBACK_HOST = "127.0.0.1"
        const val IMAGE_PATH = "/r8-smoke.png"
        const val IMAGE_WIDTH = 7
        const val IMAGE_HEIGHT = 11
    }
}
