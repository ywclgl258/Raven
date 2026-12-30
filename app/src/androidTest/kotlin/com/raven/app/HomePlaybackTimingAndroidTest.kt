package com.raven.app

import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.network.RavenHttpClient
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.feature.player.PlayerTestTags
import java.io.File
import java.net.Proxy
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.koin.core.context.GlobalContext

/** Cold page, already running app process. The same test APK can drive both host builds. */
@SdkSuppress(minSdkVersion = 31)
class HomePlaybackTimingAndroidTest {
    private val compose = createEmptyComposeRule()
    @get:Rule val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS))
        .around(compose)
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val koin = GlobalContext.get()
    private val controller by lazy { koin.get<PlayerSessionController>() }

    @Test
    fun offlineHomeAndFirstFrame() {
        val count = InstrumentationRegistry.getArguments().getString("ravenHomeSamples")?.toInt()
        assumeTrue(count != null)
        require(requireNotNull(count) in 1..100)
        check(BuildConfig.DEBUG && Build.VERSION.SDK_INT >= 31)
        val prefs = koin.get<PreferencesRepository>()
        val autoplay = runBlocking {
            check(withTimeout(60_000) { koin.get<SiteBootstrap>().awaitNavigation() } == SiteStartup.READY)
            prefs.currentSettings().autoplayVideo
        }
        val file = File.createTempFile("home-timing-", ".mp4", instrument.targetContext.cacheDir)
        try {
            instrument.context.assets.open("native-route-A.mp4").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            runBlocking { prefs.playback.setAutoplayVideo(true) }
            val client = RavenHttpClient(proxy = Proxy.NO_PROXY, retryOnConnectionFailure = false)
            repeat(count) { index ->
                val sample = TimingSample(index + 1)
                try {
                    MockWebServer().use { server ->
                        val site = VideoFixture(client, server, Uri.fromFile(file).toString())
                        server.start(ControlledLoopback.loopback, 0)
                        measure(site, sample)
                        check(site.homeRequests > 0 && site.detailRequests > 0) { "A cold request was bypassed" }
                    }
                    sample.stage = "ok"
                } finally {
                    instrument.sendStatus(2, Bundle().apply {
                        putString("ravenHome", sample.line())
                        sample.scrollWindow?.let { putString("ravenScrollWindow", it) }
                    })
                }
            }
        } finally {
            runBlocking { prefs.playback.setAutoplayVideo(autoplay) }
            file.delete()
        }
    }

    private fun measure(site: VideoFixture, sample: TimingSample) {
        val monitor = instrument.addMonitor(PlayerActivity::class.java.name, null, false)
        try {
            var started = 0L
            withBrowseFixture(fixture = site, seedResumeBanner = false, beforeLaunch = {
                sample.stage = "home"
                started = SystemClock.elapsedRealtimeNanos()
            }) { scenario ->
                val card = compose.onNodeWithTag("raven_video_card_${site.clip.id}")
                compose.waitUntil(15_000) { card.isDisplayed() }
                card.assertHasClickAction()
                sample.homeNs = SystemClock.elapsedRealtimeNanos() - started
                val anchor = card.fetchSemanticsNode().boundsInRoot.top
                sample.stage = "play"
                runBlocking {
                    // PlayerEngineListener sets isVideoFrameReady in Media3's onRenderedFirstFrame.
                    val frame = async(Dispatchers.Main.immediate, start = CoroutineStart.UNDISPATCHED) {
                        controller.state.first { it.siteId == site.id && it.mediaId == site.clip.id && it.isVideoFrameReady }
                        SystemClock.elapsedRealtimeNanos()
                    }
                    try {
                        val click = SystemClock.elapsedRealtimeNanos()
                        card.performClick()
                        compose.waitUntil(20_000) { frame.isCompleted }
                        sample.frameNs = frame.await() - click
                    } finally {
                        frame.cancel()
                    }
                }
                val detail = compose.onNodeWithTag(PlayerTestTags.PLAYER_DETAIL_PANE)
                compose.waitUntil(10_000) { detail.isDisplayed() }
                sample.stage = "return"
                val activity = checkNotNull(monitor.lastActivity) as PlayerActivity
                instrument.runOnMainSync { activity.onBackPressedDispatcher.onBackPressed() }
                compose.waitUntil(15_000) { activity.isDestroyed && card.isDisplayed() }
                assertEquals(anchor, card.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
                sample.stage = "scroll"
                measureScroll(scenario, sample)
            }
        } finally {
            monitor.lastActivity?.let { activity ->
                instrument.runOnMainSync { if (!activity.isDestroyed && !activity.isFinishing) activity.finish() }
            }
            instrument.removeMonitor(monitor)
            runBlocking { koin.get<HistoryRepository>().removeWatchProgress(site.id, site.clip.id) }
        }
    }

    private fun measureScroll(scenario: ActivityScenario<MainActivity>, sample: TimingSample) {
        check(Build.VERSION.SDK_INT >= 31)
        val metricsThread = HandlerThread("raven-scroll-metrics").apply { start() }
        val vsyncs = mutableListOf<Long>()
        val choreographer = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                vsyncs.add(frameTimeNanos)
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        val callbacks = mutableListOf<RenderedFrame>()
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
            sample.dropped += dropped
            val intended = metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            val deadline = metrics.getMetric(FrameMetrics.DEADLINE)
            val duration = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L && deadline > 0 && duration > 0) {
                callbacks.add(RenderedFrame(intended, intended + deadline, intended + duration))
            }
        }
        var width = 0f
        var height = 0f
        val from: Long
        val until: Long
        try {
            scenario.onActivity {
                val decor = it.window.decorView
                width = decor.width.toFloat()
                height = decor.height.toFloat()
                val hz = requireNotNull(decor.display).refreshRate
                require(hz > 0)
                sample.periodNs = (1_000_000_000.0 / hz).toLong()
                it.window.addOnFrameMetricsAvailableListener(listener, Handler(metricsThread.looper))
                Choreographer.getInstance().postFrameCallback(choreographer)
            }
            // Injection alone does not advance the test recomposer. Drive it in step with
            // real input so that the first semantics query after the swipe cannot render it all.
            val start = SystemClock.uptimeMillis()
            var tick = start
            fun advanceComposition() {
                val now = SystemClock.uptimeMillis()
                if (now > tick) compose.mainClock.advanceTimeBy(now - tick, ignoreFrameDuration = true)
                tick = now
            }
            fun send(action: Int, fraction: Float) {
                val event = MotionEvent.obtain(
                    start, SystemClock.uptimeMillis(), action, width * 0.55f, height * (0.8f - fraction * 0.55f), 0,
                )
                try {
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    instrument.sendPointerSync(event)
                } finally {
                    event.recycle()
                }
            }
            from = System.nanoTime()
            runBlocking {
                send(MotionEvent.ACTION_DOWN, 0f)
                for (step in 1..30) {
                    delay((start + step * 20L - SystemClock.uptimeMillis()).coerceAtLeast(0))
                    send(MotionEvent.ACTION_MOVE, step / 30f)
                    advanceComposition()
                }
                send(MotionEvent.ACTION_UP, 1f)
                val end = SystemClock.uptimeMillis() + 250
                val periodMs = (sample.periodNs / 1_000_000).coerceAtLeast(1)
                while (tick < end) {
                    delay(minOf(periodMs, end - tick))
                    advanceComposition()
                }
            }
            until = System.nanoTime()
        } finally {
            try {
                scenario.onActivity {
                    Choreographer.getInstance().removeFrameCallback(choreographer)
                    it.window.removeOnFrameMetricsAvailableListener(listener)
                }
            } finally {
                metricsThread.quitSafely()
                metricsThread.join(3_000)
                check(!metricsThread.isAlive) { "Frame metrics thread did not stop" }
            }
        }
        val intervals = vsyncs.filter { it in from..until }.zipWithNext { a, b -> b - a }.filter { it > 0 }
        sample.intervals = intervals.size
        sample.gaps = intervals.count { it > sample.periodNs * 3 / 2 }
        check(sample.intervals > 0) { "No Choreographer callbacks while scrolling" }
        val windowFrames = callbacks.filter { it.inside(from, until) }
        sample.scrollWindow = "durationNs=${until - from} callbacks=${callbacks.size}"
        val frames = if (windowFrames.isNotEmpty()) {
            sample.source = "window"
            windowFrames
        } else {
            val dump = deviceShellOutput("dumpsys gfxinfo ${instrument.targetContext.packageName} framestats")
            val profile = gfxFrames(dump)
            val last = profile.maxByOrNull { it.intended }
            sample.scrollWindow += " profile=${profile.size} lastStartNs=${last?.intended?.minus(from)}" +
                " lastEndNs=${last?.completed?.minus(from)}"
            val stats = profile.filter { it.inside(from, until) }
            if (stats.isNotEmpty()) sample.source = "gfxinfo"
            stats
        }
        sample.frames = frames.size
        sample.late = frames.count { it.completed > it.deadline }
        check(!compose.onNodeWithTag("raven_video_card_clip-1").isDisplayed()) { "Swipe did not advance the list" }
    }

    private data class RenderedFrame(val intended: Long, val deadline: Long, val completed: Long) {
        fun inside(from: Long, until: Long) =
            intended >= from && completed in (intended + 1)..until && deadline > intended && deadline < Long.MAX_VALUE
    }

    // Columns vary with the platform. Ignore other windows, layout changes, missing and pending frames.
    private fun gfxFrames(dump: String): List<RenderedFrame> =
        dump.split("Window: ").drop(1).filter { it.substringBefore('\n').contains(MainActivity::class.java.name) }
            .flatMap { window ->
                val table = window.substringAfter("---PROFILEDATA---", "").substringBefore("---PROFILEDATA---").trim()
                val columns = table.substringBefore('\n').trim().split(',')
                table.lineSequence().drop(1).mapNotNull { line ->
                    val row = line.split(',')
                    fun field(name: String) = row.getOrNull(columns.indexOf(name))?.trim()?.toLongOrNull()
                    if (field("Flags") != 0L) return@mapNotNull null
                    RenderedFrame(
                        field("IntendedVsync") ?: return@mapNotNull null,
                        field("FrameDeadline") ?: return@mapNotNull null,
                        field("FrameCompleted") ?: return@mapNotNull null,
                    )
                }.toList()
            }

    private class TimingSample(val index: Int) {
        var stage = "setup"
        var homeNs = 0L
        var frameNs = 0L
        var late = 0
        var frames = 0
        var dropped = 0
        var intervals = 0
        var gaps = 0
        var periodNs = 0L
        var source = "missing"
        var scrollWindow: String? = null
        fun line() = "$index|$stage|$homeNs|$frameNs|$late|$frames|$dropped|$gaps|$intervals|$periodNs|$source"
    }

    private class VideoFixture(
        private val client: RavenHttpClient,
        private val server: MockWebServer,
        file: String,
    ) : SitePlugin, FeedSource, VideoSource {
        override val descriptor = SiteDescriptor(
            SiteId("timing-${System.nanoTime()}"), "Playback", primaryKind = MediaKind.VIDEO, defaultHost = "timing.invalid",
        )
        override val feedSource get() = this
        override val videoSource get() = this
        private val cards = (1..60).map {
            MediaItem(id, "clip-$it", "https://timing.invalid/$it", MediaKind.VIDEO, "Clip $it", durationSeconds = 90)
        }
        val clip = cards.first()
        @Volatile var homeRequests = 0
        @Volatile var detailRequests = 0

        init {
            val home = Json.encodeToString(HomeFeed(id, primaryFeedPage = FeedPage(cards)))
            val detail = Json.encodeToString(VideoDetail(clip, streams = listOf(VideoStream("360p", "360p", file))))
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/home" -> MockResponse().setBody(home).also { homeRequests++ }
                    "/detail" -> MockResponse().setBody(detail).also { detailRequests++ }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        private suspend fun fetch(path: String): String = withContext(Dispatchers.IO) {
            val request = Request.Builder().url("http://127.0.0.1:${server.port}/$path").build()
            client.open(request).execute().use { response ->
                check(response.isSuccessful)
                requireNotNull(response.body).string()
            }
        }

        override suspend fun loadHome(language: ComicLanguage) = Json.decodeFromString<HomeFeed>(fetch("home"))
        override suspend fun loadFeed(request: FeedRequest) = error("No next page in the fixed feed")
        override suspend fun loadVideoDetail(url: String): VideoDetail {
            check(url == clip.url)
            return Json.decodeFromString<VideoDetail>(fetch("detail"))
        }
    }
}
