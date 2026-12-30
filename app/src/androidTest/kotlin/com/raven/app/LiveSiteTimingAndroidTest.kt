package com.raven.app

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.reader.GalleryPageOptions
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.sitespi.AccountReadPlugin.Companion.baseClassLoader
import com.raven.app.core.sitespi.SiteCatalog
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.browse.HomeFeedSnapshotStore
import com.raven.app.feature.browse.HomeUiState
import com.raven.app.feature.browse.HomeViewModel
import com.raven.app.feature.player.AudioWorkViewModel
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.player.PlayerViewModel
import com.raven.app.feature.player.WorkDetailCache
import com.raven.app.feature.reader.GalleryDetailViewModel
import com.raven.app.feature.reader.novel.NovelChapterCache
import com.raven.app.feature.reader.novel.NovelDetailViewModel
import dalvik.system.DexClassLoader
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.parameter.parametersOf
import org.koin.dsl.module

/**
 * Opt in with -e ravenSites all or a plus-separated list of live IDs.
 * Add -e ravenSource base with -Praven.testInstalledBase=true to isolate the verified local DEX.
 * For a failed site, -e ravenProbe true calls its feed directly and reports only exception types.
 * Timings end at the first usable ViewModel state, before rendering or media playback.
 */
@RunWith(AndroidJUnit4::class)
class LiveSiteTimingAndroidTest {
    private lateinit var metrics: NativeDeviceMetrics
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val koin get() = GlobalContext.get()
    private val prefs by lazy { koin.get<PreferencesRepository>() }
    private val access by lazy { koin.get<PrivateLibraryAccess>() }
    private val registry by lazy { koin.get<SiteRegistry>() }

    /** Identical responses for both paths, without a live site's cache or network variance. */
    @Test
    fun publicPipelineComparison() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ravenPipelineAB").toBoolean())
        comparePublicPipeline { line ->
            instrumentation.sendStatus(2, Bundle().apply { putString("ravenPipeline", line) })
        }
    }

    @Test
    fun firstAndRepeat() {
        val arguments = InstrumentationRegistry.getArguments()
        val selection = arguments.getString("ravenSites").orEmpty()
        val baseOnly = arguments.getString("ravenSource") == "base"
        val probe = arguments.getString("ravenProbe").toBoolean()
        val skipExHentai = arguments.getString("ravenSkipExHentai").toBoolean()
        assumeTrue(selection.isNotBlank())
        val requested = selection.split('+').toSet()
        val ids = SiteId.ALL_LIVE.filter { selection == "all" || it.value in requested }
        require(selection == "all" || ids.size == requested.size) { "Unknown or inactive site" }
        runBlocking {
            check(withTimeoutOrNull(60_000) { koin.get<SiteBootstrap>().awaitNavigation() } == SiteStartup.READY)
            val allowed = access.current(includeUnlocked = false)
            val targets = ids.filter { id ->
                if (skipExHentai && id == SiteId.EXHENTAI) {
                    emit(id, "skip", 0, "auth")
                    return@filter false
                }
                val eligible = allowed.allowsSite(id) && registry.get(id) != null
                if (!eligible) emit(id, "skip", 0, "unavailable")
                eligible
            }
            check(targets.isNotEmpty())
            val installed = registry.catalog.value
            val base = registry.builtIns
            check(base.map { it.id } == SiteId.ALL_LIVE + SiteId.FROZEN)
            val catalog = if (baseOnly) {
                val loader = base.first().baseClassLoader
                check(loader is DexClassLoader && base.all { it.baseClassLoader === loader })
                SiteCatalog(base, installed.statuses.filterKeys { it in SiteId.ALL_LIVE })
            } else installed
            Log.i("RavenTiming", "baseOnly=$baseOnly rustEnabled=${BuildConfig.RUST_PLUGINS}")
            metrics = NativeDeviceMetrics()
            try {
                if (baseOnly) registry.install(catalog)
                if (probe) targets.forEach { probeHome(it, catalog) } else measureViews(targets, catalog)
            } finally {
                if (baseOnly && registry.catalog.value === catalog) registry.install(installed)
            }
            metrics.report()
        }
    }

    private suspend fun probeHome(site: SiteId, catalog: SiteCatalog) {
        check(registry.catalog.value === catalog)
        measure(site, "probe") {
            val source = registry.get(site)?.feedSource ?: return@measure Sample("unavailable")
            val feed = withContext(Dispatchers.IO) { source.loadHome() }
            val populated = !feed.primaryFeedPage?.items.isNullOrEmpty() ||
                feed.sections.any { it.items.isNotEmpty() } || feed.heroItems.isNotEmpty()
            Sample(if (populated) "ok" else "empty")
        }
    }

    private suspend fun measureViews(targets: List<SiteId>, catalog: SiteCatalog) {
        val original = prefs.currentSettings().activeSiteId
        val root = File(instrumentation.targetContext.cacheDir, "timing-${System.nanoTime()}")
        val before = restoreBindings()
        try {
            installCaches(root)
            targets.chunked(4).forEach { group ->
                measureGroup(group)
                check(registry.catalog.value === catalog) { "Source changed during measurement" }
            }
        } finally {
            prefs.sites.setActiveSiteId(original)
            koin.loadModules(listOf(before))
            if (root.exists()) check(root.deleteRecursively())
            check(prefs.currentSettings().activeSiteId == original)
        }
    }

    private fun restoreBindings() = with(koin) {
        val homes = get<HomeFeedSnapshotStore>()
        val works = get<WorkDetailCache>()
        val novels = get<NovelChapterCache>()
        val pages = get<GalleryPageRepository>()
        module {
            single { homes }
            single { works }
            single { novels }
            single { pages }
        }
    }

    private fun installCaches(root: File) {
        val context = instrumentation.targetContext
        koin.loadModules(listOf(module {
            single { HomeFeedSnapshotStore(File(root, "home")) }
            single { WorkDetailCache(File(root, "work")) }
            single { NovelChapterCache(File(root, "novel")) }
            single {
                GalleryPageRepository(
                    context, get<RavenOkHttpPool>().let { it.siteOriginCalls(it.imageClient) },
                    get(), get(), { registry }, dispatchers = get(),
                    options = GalleryPageOptions(
                        cacheRootOverride = File(root, "gallery"), hostPacer = get(), errorReporter = getOrNull(),
                        isIncognito = { prefs.privacy.isIncognitoForSite(it) },
                    ),
                )
            }
        }))
    }

    private suspend fun measureGroup(group: List<SiteId>) {
        prefs.sites.setActiveSiteId(group.first())
        val homes = ViewModelStore()
        val items = linkedMapOf<SiteId, MediaItem>()
        try {
            val vm = homes.resolve<HomeViewModel>()
            // A singleton has no intervening site switch, so a second sample would be misleading.
            val passes = if (group.size == 1) 1 else 2
            for (pass in 1..passes) {
                for (site in group) {
                    val sample = measure(site, "H$pass") {
                        prefs.sites.setActiveSiteId(site)
                        val state = vm.uiState.first { it.activeSite?.id == site && !it.isLoading }
                        homeSample(state, site)
                    }
                    sample.item?.let { items.putIfAbsent(site, it) }
                    delay(350)
                }
            }
        } finally {
            homes.closeModels()
        }
        items.forEach { (site, item) ->
            for (pass in 1..2) {
                val store = ViewModelStore()
                try {
                    measure(site, "D$pass") { store.detail(item) }
                    if (item.kind.isGallery && InstrumentationRegistry.getArguments().getString("ravenRelated").toBoolean()) {
                        val vm = store.resolve<GalleryDetailViewModel>()
                        withContext(Dispatchers.Main.immediate) {
                            checkNotNull(withTimeoutOrNull(60_000L) { vm.loadSimilarWorks() }) {
                                "Related discovery did not complete"
                            }
                        }
                    }
                    delay(600)
                } finally {
                    store.closeModels()
                }
            }
        }
    }

    private suspend fun homeSample(state: HomeUiState, site: SiteId): Sample {
        val policy = access.current(includeUnlocked = false)
        val cards = state.primaryItems + state.sections.flatMap { it.items }
        val item = cards.firstOrNull { it.siteId == site && it.url.isNotBlank() && policy.allowsMedia(site, it.id) }
        if (item != null) return Sample(if (state.fromCache) "snapshot" else "ok", item)
        return Sample(if (state.authGateRequired) "auth" else reason(state.errorMessage))
    }

    private suspend inline fun <reified T : ViewModel> ViewModelStore.resolve(arg: Any? = null): T =
        withContext(Dispatchers.Main.immediate) {
            val factory = viewModelFactory {
                initializer { if (arg == null) koin.get<T>() else koin.get<T> { parametersOf(arg) } }
            }
            ViewModelProvider.create(this@resolve, factory)[T::class]
        }

    private suspend fun ViewModelStore.closeModels() = withContext(NonCancellable + Dispatchers.Main.immediate) { clear() }

    private suspend fun ViewModelStore.detail(item: MediaItem): Sample = with(item) {
        when {
            kind.isGallery -> {
                val route = RavenRoute.GalleryDetail(siteId.value, id, url, title = title, coverUrl = coverUrl)
                val state = resolve<GalleryDetailViewModel>(route).uiState.first { it.detail != null || !it.isLoading }
                val gate = if (state.authRequired) "auth" else if (state.challengeRequired) "challenge" else null
                ready(state.detail != null, state.errorMessage, gate)
            }
            kind.isNovel -> {
                val route = RavenRoute.NovelDetail(siteId.value, id, url, title, coverUrl)
                val state = resolve<NovelDetailViewModel>(route).uiState.first { it.detail != null || !it.isLoading }
                ready(state.detail != null, state.errorMessage)
            }
            kind.isAudio -> {
                val route = RavenRoute.AudioWork(siteId.value, id, url, title, coverUrl)
                val state = resolve<AudioWorkViewModel>(route).uiState.first { it.detail != null || !it.isLoading }
                ready(state.detail != null, state.loadError)
            }
            else -> {
                val args = PlayerLaunchArgs(siteId, id, url, title, coverUrl, autoplay = false)
                val state = resolve<PlayerViewModel>(args).uiState.first {
                    it.local.detail != null || it.local.loadError != null || it.local.requiresAuth ||
                        it.local.ageConfirmation || it.local.challengeRequired
                }.local
                val gate = if (state.requiresAuth) "auth" else if (state.ageConfirmation || state.challengeRequired) "challenge" else null
                ready(state.detail != null, state.loadError, gate)
            }
        }
    }

    private fun ready(ready: Boolean, error: String?, gate: String? = null) =
        Sample(if (ready) "ok" else gate ?: reason(error))

    private data class Sample(val status: String, val item: MediaItem? = null)

    private suspend fun measure(site: SiteId, phase: String, load: suspend () -> Sample): Sample {
        val start = SystemClock.elapsedRealtime()
        val result = try {
            withTimeoutOrNull(30_000L) { load() } ?: Sample("timeout")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val types = generateSequence<Throwable>(error) { it.cause }.take(6)
                .joinToString("_") { it.javaClass.simpleName.ifEmpty { "unknown" } }
            Sample(types)
        }
        emit(site, phase, SystemClock.elapsedRealtime() - start, result.status)
        metrics.checkpoint(site.value, phase)
        return result
    }

    private fun emit(site: SiteId, phase: String, elapsed: Long, status: String) {
        val line = "${site.value}|$phase|$elapsed|$status"
        Log.i("RavenTiming", line)
        instrumentation.sendStatus(2, Bundle().apply { putString("ravenTiming", line) })
    }

    private fun reason(error: String?): String {
        if (error.isNullOrBlank()) return "empty"
        httpStatus.find(error)?.let { return "http" + it.groupValues[1] }
        return reasons.entries.firstOrNull { entry -> entry.value.any { error.contains(it, ignoreCase = true) } }?.key ?: "error"
    }

    private val httpStatus = Regex("""(?i)HTTP(?:/[^ ]+)?[：: ]+([45]\d\d)""")
    private val reasons = mapOf(
        "challenge" to listOf("验证", "challenge", "Cloudflare"),
        "auth" to listOf("登录", "授权", "年龄", "401"),
        "limited" to listOf("频繁", "429", "限流"),
        "timeout" to listOf("超时", "timeout"),
        "dns" to listOf("域名", "resolve", "DNS"),
        "parse" to listOf("解析", "格式", "parse"),
        "forbidden" to listOf("403", "拒绝"),
        "missingImages" to listOf("未找到可浏览的图片"),
        "pageGap" to listOf("未加载完整", "分页"),
        "unrecognized" to listOf("无法识别"),
        "noStream" to listOf("播放地址"),
        "eof" to listOf("EOF", "unexpected end"),
        "reset" to listOf("reset", "broken pipe", "closed"),
        "http" to listOf("HTTP"),
        "network" to listOf("网络", "连接", "SSL"),
    )
}
