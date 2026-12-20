@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.TextureView
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.descendants
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.player.PlayerTestTags
import com.raven.app.feature.reader.ReaderTestTags
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Opt in with -e ravenSites all or a plus-separated list of live IDs. No media or query text in reports. */
@RunWith(AndroidJUnit4::class)
class LiveJourneyAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val koin get() = GlobalContext.get()
    private val prefs by lazy { koin.get<PreferencesRepository>() }
    private val video by lazy { koin.get<PlayerSessionController>() }
    private val audio by lazy { koin.get<AudioPlaybackController>() }
    private val nodes by lazy {
        compose.onAllNodes(SemanticsMatcher("visible") { !it.boundsInWindow.isEmpty }, useUnmergedTree = true)
    }
    private val SemanticsNode.tag get() = config.getOrNull(SemanticsProperties.TestTag).orEmpty()
    private val SemanticsNode.label get() = config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text.orEmpty()
    private val explore get() = args.getString("explore") == "true"
    private var started = 0L

    @Test
    fun searchToContent() {
        val selection = args.getString("ravenSites").orEmpty()
        assumeTrue(selection.isNotEmpty())
        val ids = if (selection == "all") SiteId.ALL_LIVE else selection.split('+').distinct().map { SiteId.of(it) }
        require(ids.all { it in SiteId.ALL_LIVE })
        val allowed = runBlocking {
            check(withTimeoutOrNull(60_000) { koin.get<SiteBootstrap>().awaitNavigation() } == SiteStartup.READY)
            koin.get<PrivateLibraryAccess>().current(includeUnlocked = false)
        }
        val registry = koin.get<SiteRegistry>()
        val original = runBlocking { prefs.currentSettings() }
        try {
            if (!original.incognitoMode) runBlocking { prefs.privacy.setIncognitoMode(true) }
            ids.forEach { site ->
                started = SystemClock.elapsedRealtime()
                if (allowed.allowsSite(site) && registry.get(site) != null) {
                    visit(site)
                } else emit(site, "skip", "unavailable")
            }
        } finally {
            runBlocking {
                if (!original.incognitoMode) prefs.privacy.setIncognitoMode(false)
                if (prefs.currentSettings().activeSiteId != original.activeSiteId) prefs.sites.setActiveSiteId(original.activeSiteId)
                check(prefs.currentSettings().incognitoMode == original.incognitoMode)
            }
        }
    }

    private fun visit(site: SiteId) {
        val enter = args.getString("enter") == "true"
        val route = RavenRoute.Search(initialQuery = query(site).takeUnless { enter }, sourceSiteId = site.value)
        val intent = MainActivityIntentContract.createNavigateIntent(instrument.targetContext, route)
        emit(site, "start", "online")
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            if (args.getString("landscape") == "true") {
                scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
                waitFor(4_000) { instrument.targetContext.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
            }
            scenario.onActivity {
                val config = it.resources.configuration
                emit(site, "viewport", "${config.screenWidthDp}x${config.screenHeightDp}")
            }
            if (enter) {
                val form = waitFor(8000) { ui ->
                    ui.has("search_query_field") || ui.has("search_auth_required") || ui.has("search_site_channels")
                }
                if (form.has("search_query_field")) {
                    submit(query(site))
                    emit(site, "submit", "typed")
                } else if (!form.has("search_site_channels")) return emit(site, "search", form.issue())
            }
            openResult(site, findResults(site))
        }
    }

    private fun openResult(site: SiteId, search: List<SemanticsNode>) {
        val results = if (args.getString("scroll") == "true") scrollResults(site, search) else search
        val cards = results.cards()
        val bounds = cards.associate { it.tag to it.boundsInWindow }
        val card = cards.getOrNull(args.getString("card")?.toIntOrNull() ?: 0) ?: cards.firstOrNull()
            ?: return emit(site, "search", search.issue())
        emit(site, "search", "cards-${cards.size}")
        tap(card.tag)
        val detail = waitFor(34_000) { ui ->
            ui.any { it.tag in destinations && !it.config.contains(SemanticsProperties.Disabled) } ||
                ui.has("raven_error_retry") || ui.has(ReaderTestTags.GALLERY_FIND_ALTERNATIVE)
        }
        if (detail.has(ReaderTestTags.GALLERY_FIND_ALTERNATIVE)) {
            emit(site, "detail", if (detail.has(ReaderTestTags.GALLERY_DETAIL_PRIMARY_CTA)) "conflict" else "alternative")
            pressBack()
            emit(site, "return", if (waitFor(3500) { it.has(card.tag) }.has(card.tag)) "ok" else "lost")
            return
        }
        val dest = detail.firstOrNull { it.tag in destinations }
            ?: return emit(site, "detail", detail.issue())
        val type = destinations.getValue(dest.tag)
        val disabled = dest.config.contains(SemanticsProperties.Disabled)
        emit(site, "detail", if (disabled) "disabled-$type" else type)
        if (disabled) return
        if (type == "reader") {
            emit(site, "layout", if (detail.has(ReaderTestTags.GALLERY_DETAIL_TWO_PANE)) "split" else "single")
        }
        if (type != "video") tap(dest.tag, scroll = true)
        val result = checkContent(site, type)
        emit(site, type, result)
        if (type == "audio") instrument.runOnMainSync { audio.stop() }
        if (type == "video") instrument.runOnMainSync { video.currentPlayer()?.pause() }
        if (result == "ok" || type == "video") {
            pressBack()
            val back = waitFor(3500) { ui -> ui.cards().isNotEmpty() || ui.has(dest.tag) && type != "video" }
            if (back.has(dest.tag) && type != "video") pressBack()
            val restored = waitFor(3500) { ui -> ui.has(card.tag) }
            emit(site, "return", if (restored.has(card.tag)) "ok" else restored.issue())
            if (restored.has(card.tag) && explore) {
                compose.mainClock.advanceTimeBy(500)
                val stable = nodes.fetchSemanticsNodes().firstOrNull { it.tag == card.tag } ?: return emit(site, "anchor", "lost")
                val delta = stable.boundsInWindow.top - bounds.getValue(card.tag).top
                emit(site, "anchor", "dy${delta.toInt()}")
            }
        }
    }

    private fun scrollResults(site: SiteId, ui: List<SemanticsNode>): List<SemanticsNode> {
        val grid = listOf("browse_video_grid", "browse_gallery_grid", "browse_mixed_grid")
            .firstOrNull { ui.has(it) } ?: return ui
        val before = ui.cards().map { it.tag }.toSet()
        compose.onNodeWithTag(grid, true).performTouchInput { swipeUp(durationMillis = 500) }
        compose.mainClock.advanceTimeBy(700)
        val after = waitFor(1_300) { list -> list.cards().any { it.tag !in before } }
        val moved = after.cards().any { it.tag !in before }
        emit(site, "scroll", if (moved) "moved" else "same")
        emit(site, "header", if (after.has("search_edit_button")) "compact" else "expanded")
        return after
    }

    private fun submit(query: String) {
        compose.onNode(hasSetTextAction(), useUnmergedTree = true).performTextReplacement(query)
        waitFor(3_000) { it.has("search_submit_button") }
        tap("search_submit_button")
    }

    private fun findResults(site: SiteId): List<SemanticsNode> {
        val ready = { ui: List<SemanticsNode> ->
            ui.cards().isNotEmpty() || ui.searchFailed() || ui.has("directory_jump_card") || ui.has("search_site_channels")
        }
        val first = waitFor(42_000, ready)
        val channel = first.firstOrNull { it.tag.startsWith("search_channel_feed:") }
        if (channel != null || first.has("directory_jump_card")) {
            emit(site, "via", if (channel != null) "channel" else "directory")
            if (channel != null) tap(channel.tag) else {
                val entries = first.filter { it.tag == "directory_jump_card" }
                val index = (args.getString("directory")?.toIntOrNull() ?: 0).coerceIn(entries.indices)
                emit(site, "entries", "count-${entries.size}")
                compose.onAllNodes(SemanticsMatcher("directory") { it.tag == "directory_jump_card" }, true)[index]
                    .performTouchInput { click() }
            }
            return waitFor(35_000) { it.cards().isNotEmpty() || it.has("raven_error_retry") || it.has("raven_empty_state") }
        }
        val alternative = args.getString("alternative") ?: return first
        if (first.none { it.label == "修改关键词" }) return first
        compose.onNodeWithText("修改关键词").performTouchInput { click() }
        val ui = waitFor(2_000) { list -> list.any { it.config.getOrNull(SemanticsProperties.Focused) == true } }
        val focused = ui.any { it.config.getOrNull(SemanticsProperties.Focused) == true }
        emit(site, "edit", if (focused) "focused" else "unfocused")
        submit(alternative)
        waitFor(2_000) { list -> list.none { it.label == "修改关键词" } }
        return waitFor(30_000, ready)
    }

    private fun checkContent(site: SiteId, type: String): String {
        if (type == "video") return checkVideo(site)
        if (type == "audio") {
            fun playing() = audio.state.value?.let { it.siteId == site && it.isPlaying && it.positionMs > 300 } == true
            val ui = waitFor(18_000) { playing() || audio.state.value?.let { it.siteId == site && it.errorMessage != null } == true }
            return if (playing()) "ok" else ui.issue()
        }
        val ready = { screen: List<SemanticsNode> ->
            screen.readable(type) || screen.has("raven_error_retry") || screen.has("reader_retry_page")
        }
        var ui = waitFor(35_000, ready)
        if (type == "reader" && !ui.readable(type) && ui.has("reader_retry_page")) {
            emit(site, "retry", "page")
            compose.onAllNodes(SemanticsMatcher("retry") { it.tag == "reader_retry_page" && !it.boundsInWindow.isEmpty }, true)[0]
                .performTouchInput { click() }
            waitFor(2_000) { !it.has("reader_retry_page") }
            ui = waitFor(20_000, ready)
        }
        if (!ui.readable(type)) return ui.issue()
        if (type == "reader") checkReaderControls(site, ui)
        if (type == "novel") emit(site, "content", if (ui.illustrated()) "illustrated" else "text")
        return "ok"
    }

    private fun checkReaderControls(site: SiteId, ui: List<SemanticsNode>) {
        val bars = listOf(ReaderTestTags.READER_TOP_BAR, ReaderTestTags.READER_BOTTOM_BAR)
        fun toggle(show: Boolean): Boolean {
            tap(ReaderTestTags.READER_SCREEN)
            val matches = { screen: List<SemanticsNode> -> bars.all { screen.has(it) == show } }
            return matches(waitFor(2_500, matches))
        }
        val shown = bars.all { ui.has(it) } || toggle(true)
        if (shown && explore) {
            val tools = nodes.fetchSemanticsNodes()
            if (tools.has(ReaderTestTags.READER_CHAPTER_PICKER)) checkChapters(site)
            if (tools.has("reader_open_thumbnails")) checkThumbnails(site)
        }
        val closed = nodes.fetchSemanticsNodes().none { it.tag in bars } || toggle(false)
        emit(site, "toolbar", if (shown && closed) "ok" else "check")
    }

    private fun checkChapters(site: SiteId) {
        tap(ReaderTestTags.READER_CHAPTER_PICKER)
        val sheet = ReaderTestTags.READER_CHAPTERS_SHEET
        waitFor(12_000) { it.has(sheet) && it.has("gallery_chapter_tile") }
        val ui = settled()
        if (!ui.has(sheet)) return emit(site, "chapters", "missing")
        val tiles = ui.filter { it.tag == "gallery_chapter_tile" }
        val active = tiles.count { it.config.getOrNull(SemanticsProperties.Selected) == true }
        emit(site, "chapters", "tiles${tiles.size}-current$active")
        if (ui.has("chapter_sort_chip") && tiles.size > 1) {
            tap("chapter_sort_chip")
            val sorted = settled()
            emit(site, "sort", if (sorted.currentTile()) "current" else "missing")
            if (sorted.has("chapter_filter_read") && sorted.has("chapter_locate_current")) {
                tap("chapter_filter_read")
                val filtered = settled()
                emit(site, "filtered", if (filtered.has("raven_empty_state")) "empty" else "items")
                tap("chapter_locate_current")
                emit(site, "locate", if (settled().currentTile()) "ok" else "missing")
            }
        }
        if (args.getString("changeChapter") == "true" && ui.has("chapter_jump_open")) {
            tap("chapter_jump_open")
            compose.onNode(hasSetTextAction(), useUnmergedTree = true).performTextReplacement("2")
            tap("chapter_jump")
            waitFor(4_000) { !it.has(sheet) }
            val after = waitFor(30_000) { it.readable("reader") || it.has("reader_retry_page") }
            emit(site, "switch", if (after.readable("reader") && !after.has(sheet)) "readable" else after.issue())
        } else closeSheet(sheet)
    }

    private fun settled(): List<SemanticsNode> {
        compose.mainClock.advanceTimeBy(600)
        return nodes.fetchSemanticsNodes()
    }

    private fun List<SemanticsNode>.currentTile() = count {
        it.tag == "gallery_chapter_tile" && it.config.getOrNull(SemanticsProperties.Selected) == true
    } == 1

    private fun checkThumbnails(site: SiteId) {
        tap("reader_open_thumbnails")
        val sheet = ReaderTestTags.READER_THUMBNAILS_SHEET
        val tag = "reader_thumbnail_2"
        val ui = waitFor(3_000) { it.has(sheet) && it.has(tag) }
        if (ui.has(tag)) {
            tap(tag)
            val result = waitFor(10_000) { !it.has(sheet) && it.hasPage(2) }
            emit(site, "page", if (result.hasPage(2) && !result.has(sheet)) "second" else "check")
        } else emit(site, "page", "unavailable")
        if (nodes.fetchSemanticsNodes().has(sheet)) closeSheet(sheet)
    }

    private val SemanticsNode.descriptions get() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun List<SemanticsNode>.hasPage(page: Int) = any { "第 $page 页" in it.descriptions }
    private fun List<SemanticsNode>.illustrated() = any { it.tag == "raven_image_ready" && "章节插图" in it.descriptions }

    private fun closeSheet(tag: String) {
        pressSystemBackOnDialog()
        waitFor(3_000) { !it.has(tag) }
    }

    private fun checkVideo(site: SiteId): String {
        val ready = waitFor(22_000) { ui ->
            val state = video.state.value
            state.siteId == site && (state.playWhenReady || state.currentStream != null) ||
                ui.has(PlayerTestTags.PLAYER_ERROR_RETRY)
        }
        if (ready.has(PlayerTestTags.PLAYER_ERROR_RETRY)) return ready.issue()
        val initial = video.state.value
        emit(site, "transport", if (initial.playWhenReady) "autoplay" else "manual")
        if (!initial.playWhenReady && ready.has(PlayerTestTags.PLAYER_PLAY_PAUSE)) {
            tap(PlayerTestTags.PLAYER_PLAY_PAUSE)
        }
        var first: Frame? = null
        var last: Frame? = null
        val ui = waitFor(24_000) { screen ->
            last = frame(site)
            if (first == null && last?.visible == true && last?.playing == true) first = last
            last?.advancedFrom(first) == true || screen.has(PlayerTestTags.PLAYER_ERROR_RETRY)
        }
        val state = video.state.value
        val sample = last ?: return ui.issue()
        emit(site, "frames", "n${sample.count}-ms${sample.position}-view${sample.visible}-clock${state.positionMs}-first${state.isVideoFrameReady}")
        if (sample.advancedFrom(first)) {
            checkPlayerControls(site, ui)
            return "ok"
        }
        if (state.errorCode != null) return "media-${state.errorCode}"
        if (!state.playWhenReady) return "paused"
        return if (state.isBuffering) "buffering" else ui.issue()
    }

    private fun checkPlayerControls(site: SiteId, ui: List<SemanticsNode>) {
        val surface = ui.firstOrNull { it.tag == PlayerTestTags.PLAYER_SURFACE }?.boundsInWindow
        val pane = ui.firstOrNull { it.tag == PlayerTestTags.PLAYER_DETAIL_PANE }?.boundsInWindow
        val separated = surface != null && pane != null && !surface.overlaps(pane)
        emit(site, "layout", if (separated) "separate" else "check")
        if (!ui.has(PlayerTestTags.PLAYER_PLAY_PAUSE) && ui.has(PlayerTestTags.PLAYER_GESTURE_LAYER)) {
            tap(PlayerTestTags.PLAYER_GESTURE_LAYER)
        }
        val controls = waitFor(2_000) { it.has(PlayerTestTags.PLAYER_PLAY_PAUSE) }
        if (!controls.has(PlayerTestTags.PLAYER_PLAY_PAUSE)) return emit(site, "pause", "hidden")
        tap(PlayerTestTags.PLAYER_PLAY_PAUSE)
        waitFor(2_000) { !video.state.value.playWhenReady }
        emit(site, "pause", if (video.state.value.playWhenReady) "missed" else "ok")
        if (!explore || video.state.value.playWhenReady) return
        val paused = nodes.fetchSemanticsNodes()
        if (paused.has(PlayerTestTags.PLAYER_SEEK_FORWARD) && video.state.value.durationMs > 12_000) {
            val original = onMain { video.currentPositionMs() }
            tap(PlayerTestTags.PLAYER_SEEK_FORWARD)
            waitFor(5_000) { onMain { video.currentPositionMs() } > original + 500 && !video.state.value.isBuffering }
            val step = onMain { video.currentPositionMs() } - original
            tap(PlayerTestTags.PLAYER_SEEK_BACK)
            waitFor(5_000) { !video.state.value.isBuffering }
            val drift = onMain { video.currentPositionMs() } - original
            emit(site, "seek", "step${step}-drift${drift}-paused${!video.state.value.playWhenReady}")
        }
        if (video.state.value.durationMs > 6_000 && nodes.fetchSemanticsNodes().has(PlayerTestTags.PLAYER_TIME_LABEL)) {
            checkPositionEditor(site)
        }
        if (nodes.fetchSemanticsNodes().has(PlayerTestTags.PLAYER_SPEED_PILL)) {
            tap(PlayerTestTags.PLAYER_SPEED_PILL)
            val sheet = PlayerTestTags.PLAYER_SPEED_SHEET
            val opened = waitFor(3_000) { it.has(sheet) }.has(sheet)
            if (opened) closeSheet(sheet)
            emit(site, "speed", if (opened && !video.state.value.playWhenReady) "ok" else "check")
        }
    }

    private fun checkPositionEditor(site: SiteId) {
        tap(PlayerTestTags.PLAYER_TIME_LABEL)
        val sheet = "player_seek_time_sheet"
        if (!waitFor(2_500) { it.has(sheet) }.has(sheet)) return emit(site, "time", "missing")
        val seconds = compose.onNodeWithTag("player_seek_seconds", true)
        val confirm = "player_seek_confirm"
        seconds.performTextReplacement("67")
        val invalid = settled().any { it.tag == confirm && it.config.contains(SemanticsProperties.Disabled) }
        seconds.performTextReplacement("5")
        tap(confirm, scroll = true)
        val closed = !waitFor(3_000) { !it.has(sheet) }.has(sheet)
        if (!closed) closeSheet(sheet)
        var shown = false
        waitFor(6_000) {
            shown = shown || it.has(PlayerTestTags.PLAYER_WAITING_FRAME)
            !video.state.value.isBuffering
        }
        emit(site, "framehint", if (shown) "visible" else "not-observed")
        val position = onMain { video.currentPositionMs() }
        emit(site, "time", "blocked${invalid}-closed${closed}-ms${position}-paused${!video.state.value.playWhenReady}")
    }

    private data class Frame(
        val position: Long,
        val count: Int,
        val timestamp: Long,
        val visible: Boolean,
        val playing: Boolean,
    ) {
        fun advancedFrom(first: Frame?) = first != null && visible && playing &&
            position - first.position >= 600 && timestamp > first.timestamp && count > first.count
    }

    private fun frame(site: SiteId): Frame? = onMain {
        if (video.state.value.siteId != site) return@onMain null
        val player = video.currentPlayer() ?: return@onMain null
        val decor = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<PlayerActivity>().firstOrNull()?.window?.decorView
        val host = (decor as? ViewGroup)?.descendants?.filterIsInstance<PlayerView>()?.firstOrNull { it.player === player }
        val view = host?.videoSurfaceView as? TextureView
        val visible = view != null && view.isShown && view.isAvailable && view.alpha > 0 &&
            view.getGlobalVisibleRect(Rect()) && view.hasWindowFocus()
        Frame(
            player.currentPosition, player.videoDecoderCounters?.renderedOutputBufferCount ?: 0,
            view?.surfaceTexture?.timestamp ?: 0L, visible, player.isPlaying,
        )
    }

    private fun List<SemanticsNode>.readable(type: String): Boolean {
        if (type == "novel") return has("novel_reader_viewport") &&
            (illustrated() || any { it.tag == "novel_paragraph" && it.label.isNotBlank() })
        return has(ReaderTestTags.READER_SCREEN) && any { node ->
            node.descriptions.any { it.startsWith("第 ") && it.endsWith(" 页") }
        }
    }

    private fun tap(tag: String, scroll: Boolean = false) {
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true)
        if (scroll) node.performScrollTo()
        node.performTouchInput { click() }
    }

    private fun waitFor(ms: Long, ready: (List<SemanticsNode>) -> Boolean): List<SemanticsNode> {
        val deadline = SystemClock.elapsedRealtime() + ms
        var ui: List<SemanticsNode>
        do {
            ui = nodes.fetchSemanticsNodes(atLeastOneRootRequired = false)
            if (ready(ui)) return ui
            // Media3 uses wall time. Drive Compose delays (ticker, slow-load hints) during the same wait.
            runBlocking { delay(180) }
            compose.mainClock.advanceTimeBy(180)
        } while (SystemClock.elapsedRealtime() < deadline)
        return ui
    }

    private fun List<SemanticsNode>.has(tag: String) = any { it.tag == tag }
    private fun List<SemanticsNode>.cards() = filter {
        (it.tag.startsWith("raven_video_card_") || it.tag.startsWith("raven_gallery_card_")) && it.boundsInWindow.height >= 120f
    }
    private fun List<SemanticsNode>.searchFailed() = has("raven_error_retry") || has("search_auth_required") || any { it.label == "没有找到匹配结果" }
    private fun List<SemanticsNode>.issue(): String {
        val message = firstOrNull { it.config.contains(SemanticsProperties.LiveRegion) && it.label.isNotBlank() }
        val copy = message?.label ?: joinToString(" ") { it.label }
        if (has("novel_catalog_action")) return "catalog"
        if (has("auth_gate_age_confirmation_button")) return "confirmation"
        if (has("search_auth_required")) return "auth"
        if (has("search_loading")) return "still-loading"
        if (has("search_site_channels")) return "channels"
        if (has("reader_content_loading")) return "loading-content"
        if (has("raven_empty_state")) return "empty"
        if (has("reader_retry_page")) return "page-error"
        if (has("reader_page_loading")) return "page-loading"
        if (has("site_feed_directory_list")) return "subdirectory"
        val reason = hints.entries.firstOrNull { pair -> pair.value.any { copy.contains(it, ignoreCase = true) } }?.key
        return reason ?: listOf("raven_error_retry", "browse_search_screen", "gallery_detail_screen", "reader_screen",
            "novel_reader_viewport", "player_screen", "browse_site_feed_screen").firstOrNull { has(it) } ?: "unresolved"
    }

    private fun emit(site: SiteId, phase: String, status: String) {
        val ms = SystemClock.elapsedRealtime() - started
        instrument.sendStatus(2, Bundle().apply { putString("journey", "${site.value}|$phase|$ms|$status") })
    }

    private fun query(id: SiteId) = args.getString("query") ?: queries.entries.firstOrNull { id in it.key }?.value ?: "cosplay"

    private val queries = mapOf(
        SiteId.NOVEL_SITES to "魔法",
        SiteId.SERIAL_COMIC_SITES to "海贼",
        SiteId.ANIME_SITES.toList() to "海贼",
        SiteId.AUDIO_SITES to "雨",
        SiteId.COMIC_SITES to "love",
        SiteId.VIDEO_SITES to "office",
    )
    private val destinations = mapOf(
        PlayerTestTags.PLAYER_SCREEN to "video",
        ReaderTestTags.GALLERY_DETAIL_PRIMARY_CTA to "reader",
        "novel_read_action" to "novel",
        "audio_play_action" to "audio",
    )
    private val hints = mapOf(
        "empty" to listOf("没有找到匹配结果"),
        "auth" to listOf("需要登录", "请登录", "登录后", "授权", "年龄验证"),
        "challenge" to listOf("安全验证", "人机验证", "站点验证", "Cloudflare"),
        "limited" to listOf("频繁", "429", "限流"),
        "timeout" to listOf("超时", "timeout"),
        "dns" to listOf("解析域名", "DNS", "UnknownHost"),
        "blocked" to listOf("403", "被拒绝"),
        "server" to listOf("500", "502", "503", "504", "服务器"),
        "network" to listOf("网络", "连接", "证书", "SSL"),
        "parse" to listOf("解析", "格式", "结构"),
        "error" to listOf("加载失败", "无法加载", "连接失败", "重试"),
    )
}
