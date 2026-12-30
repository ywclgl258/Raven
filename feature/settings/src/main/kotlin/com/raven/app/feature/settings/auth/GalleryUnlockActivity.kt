package com.raven.app.feature.settings.auth

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.isRuntimeReady
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.settings.R
import com.raven.app.feature.settings.auth.GalleryUnlockProgress.Step
import org.json.JSONObject
import org.koin.android.ext.android.getKoin

/**
 * Unlocks the full image set of a challenge-protected gallery.
 *
 * It loads the album in the shared, user-verified challenge WebView profile, then for each reader
 * page clicks the site's own "继续阅读" button and waits for the remaining photos to appear. Any
 * Cloudflare Turnstile the site renders is completed by the user in this visible WebView (never
 * auto-solved). The collected image URLs are handed to the unlock cache for the plugin.
 */
class GalleryUnlockActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var siteId: SiteId = SiteId.LOCAL
    private var albumUrl: String = ""
    private var albumId: String = ""
    private var unlockHosts: Set<String> = emptySet()
    private var mediaHosts: List<String> = emptyList()
    private var albumTitle: String = ""
    private var attempt = GalleryUnlockProgress()
    private val currentPage get() = attempt.page
    private val totalPages get() = attempt.pages
    private var statusText by mutableStateOf("正在打开图集…")
    private var progress by mutableFloatStateOf(0f)
    private var failed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        // A per-page unlock is a short, user-solved check, so it floats as a compact card instead
        // of replacing the whole screen.
        setTheme(R.style.Theme_Raven_ChallengeWindow)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
        if (!isRuntimeReady || !readIntent()) {
            finish()
            return
        }
        onBackPressedDispatcher.addCallback(this) { cancelUnlock() }
        setContent {
            RavenTheme { ChallengeWindowFrame { UnlockContent() } }
        }
        applyChallengeWindowSize()
    }

    @Composable
    private fun UnlockContent() {
        Column(
            modifier = Modifier.fillMaxSize().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("解锁完整图集", style = MaterialTheme.typography.titleLarge)
            Text(statusText, style = MaterialTheme.typography.bodyMedium)
            RavenLinearProgress(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Text(
                "如出现安全验证，请在本页完成；应用会在通过后自动继续抓取剩余图片。",
                style = MaterialTheme.typography.bodySmall,
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (!failed) AndroidView(
                    factory = { ctx ->
                        buildUnlockWebView(ctx, unlockHosts, ::onRendererGone, ::onLoaded).also {
                            webView = it
                            it.loadUrl(albumUrl)
                        }
                    },
                    onRelease = ::releaseBrowser,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            RavenSecondaryButton(
                text = if (failed) "重试" else getString(android.R.string.cancel),
                onClick = { if (failed) retry() else cancelUnlock() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    private fun readIntent(): Boolean {
        val raw = intent.getStringExtra(EXTRA_SITE_ID)?.trim().orEmpty()
        siteId = runCatching { SiteId.of(raw) }.getOrNull() ?: return false
        albumUrl = intent.getStringExtra(EXTRA_ALBUM_URL)?.trim().orEmpty()
        if (!albumUrl.startsWith("https://")) return false
        val registry = runCatching { getKoin().get<SiteRegistry>() }.getOrNull() ?: return false
        val descriptor = registry.record(siteId)?.descriptor ?: return false
        if (!descriptor.matchesHost(albumUrl.hostLowercase())) return false
        // Main-frame navigation stays on the site's own hosts; Turnstile renders in a sub-frame.
        unlockHosts = buildSet {
            addAll(descriptor.allHosts)
            add(CHALLENGE_HOST)
        }
        mediaHosts = descriptor.networkProfile.mediaDomains.toList()
        albumId = albumUrl.albumIdLowercase()
        return albumId.isNotBlank()
    }

    private fun onLoaded(view: WebView) {
        if (webView !== view || failed) return
        evaluate(GalleryUnlockScripts.discoverPages()) { json ->
            val probe = runCatching { JSONObject(json ?: "{}") }.getOrNull()
            when (attempt.discover(probe?.optBoolean("challenge") == true, probe?.optInt("pages") ?: 0)) {
                Step.CHALLENGE -> return@evaluate showChallenge()
                Step.INVALID_PAGINATION -> return@evaluate failPage(R.string.gallery_unlock_pagination_error)
                Step.EXPAND -> if (currentPage == 1) albumTitle = probe?.optString("title").orEmpty().trim()
                else -> return@evaluate
            }
            statusText = "第 $currentPage/$totalPages 页：展开图片中…"
            revealCurrent()
        }
    }

    /**
     * Clicks the site's expand control, then polls [GalleryUnlockScripts.collect] until the image
     * count stops growing. Android's `evaluateJavascript` never awaits a Promise, so expansion and
     * collection are driven from Kotlin instead of resolving inside the page.
     */
    private fun revealCurrent() {
        evaluate(GalleryUnlockScripts.clickExpand()) {
            pollCollected(previous = emptySet(), stable = 0, waitedMs = 0L)
        }
    }

    private fun pollCollected(previous: Set<String>, stable: Int, waitedMs: Long) {
        evaluate(GalleryUnlockScripts.collect(mediaHosts)) { json ->
            val result = runCatching { JSONObject(json ?: "{}") }.getOrNull()
            if (result?.optBoolean("challenge") == true) {
                attempt.discover(challenge = true, lastPage = 0)
                return@evaluate showChallenge()
            }
            val items = result?.optJSONArray("items") ?: return@evaluate failPage()
            val urls = buildMap {
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val url = item.optString("url").takeIf { it.startsWith("https://") } ?: continue
                    put(url, item.optString("full").takeIf { it.startsWith("https://") })
                }
            }
            val pending = result.optBoolean("pending", true)
            val nextStable = if (!pending && previous == urls.keys) stable + 1 else 0
            val page = currentPage
            val step = attempt.accept(urls, nextStable >= STABLE_POLLS, pending)
            if (step == Step.WAIT) {
                if (waitedMs >= MAX_WAIT_MS) return@evaluate failPage()
                val view = webView ?: return@evaluate
                view.postDelayed({
                    if (webView === view && !failed) pollCollected(urls.keys, nextStable, waitedMs + POLL_INTERVAL_MS)
                }, POLL_INTERVAL_MS)
                return@evaluate
            }
            progress = page.toFloat() / totalPages
            if (step == Step.COMPLETE && attempt.publish(siteId, albumId, albumTitle)) {
                setResult(RESULT_OK)
                finish()
            } else if (step == Step.NEXT) {
                statusText = "第 $currentPage/$totalPages 页：加载中…"
                webView?.loadUrl("$albumUrl/$currentPage")
            }
        }
    }

    private fun showChallenge() {
        statusText = "请在本页完成安全验证，通过后会自动继续…"
    }

    private fun failPage(message: Int = R.string.gallery_unlock_missing_page) {
        attempt.close()
        failed = true
        statusText = getString(message, currentPage)
    }

    private fun evaluate(script: String, callback: (String?) -> Unit) {
        val view = webView ?: return
        view.evaluateJavascript(script) { raw ->
            if (webView === view && !failed && !isFinishing && !isDestroyed) callback(decodeEvaluatedString(raw))
        }
    }

    private fun cancelUnlock() {
        failed = true
        attempt.close()
        finish()
    }

    private fun retry() {
        failed = false
        attempt = GalleryUnlockProgress()
        progress = 0f
        statusText = "正在重新打开图集…"
    }

    private fun onRendererGone(view: WebView) {
        if (webView !== view) return
        attempt.close()
        failed = true
        statusText = "网页进程已退出，请重试。"
        releaseBrowser(view)
    }

    private fun releaseBrowser(view: WebView) {
        if (webView !== view) return
        webView = null
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        runCatching { view.destroy() }.onFailure { RavenLog.w(TAG, "unlock webview dispose failed") }
    }

    companion object {
        private const val TAG = "GalleryUnlock"
        private const val EXTRA_SITE_ID = "com.raven.app.extra.UNLOCK_SITE_ID"
        private const val EXTRA_ALBUM_URL = "com.raven.app.extra.UNLOCK_ALBUM_URL"
        private const val POLL_INTERVAL_MS = 700L
        private const val STABLE_POLLS = 3
        private const val MAX_WAIT_MS = 20_000L

        fun createIntent(context: Context, siteId: SiteId, albumUrl: String): Intent =
            Intent(context, GalleryUnlockActivity::class.java)
                .putExtra(EXTRA_SITE_ID, siteId.value)
                .putExtra(EXTRA_ALBUM_URL, albumUrl)
    }
}
