package com.raven.app.feature.settings.auth

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.webkit.WebView
import androidx.activity.ComponentActivity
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
import com.raven.app.core.designsystem.component.RavenLinearProgress
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.UnlockedGallery
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.koin.android.ext.android.getKoin

/**
 * Unlocks the full image set of a challenge-protected gallery.
 *
 * It loads the album in the shared, user-verified challenge WebView profile, then for each reader
 * page clicks the site's own "继续阅读" button and waits for the remaining photos to appear. Any
 * Cloudflare Turnstile the site renders is completed by the user in this visible WebView (never
 * auto-solved). The collected image URLs are handed to [GalleryUnlockCache] for the plugin.
 */
class GalleryUnlockActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var siteId: SiteId = SiteId.LOCAL
    private var albumUrl: String = ""
    private var albumId: String = ""
    private var unlockHosts: Set<String> = emptySet()
    private var totalPages: Int = 1
    private var currentPage: Int = 1
    private val collected = LinkedHashMap<Int, Pair<String, String?>>()
    private var lastIndexBase = 0
    private var statusText by mutableStateOf("正在打开图集…")
    private var progress by mutableFloatStateOf(0f)
    private var failed by mutableStateOf(false)
    private val advancing = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
        if (!readIntent()) {
            finish()
            return
        }
        setContent {
            RavenTheme { UnlockContent() }
        }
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
                AndroidView(
                    factory = { ctx ->
                        buildUnlockWebView(ctx, unlockHosts) { _, url -> onLoaded(url) }.also {
                            webView = it
                            it.loadUrl(albumUrl)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            RavenSecondaryButton(
                text = if (failed) "重试" else "完成并返回",
                onClick = { if (failed) retry() else finishWithResult() },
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
        val descriptor = registry.get(siteId)?.descriptor ?: return false
        if (!descriptor.matchesHost(albumUrl.hostLowercase())) return false
        // Main-frame navigation stays on the site's own hosts; Turnstile renders in a sub-frame.
        unlockHosts = buildSet {
            addAll(descriptor.allHosts)
            add(CHALLENGE_HOST)
        }
        albumId = albumUrl.albumIdLowercase()
        return albumId.isNotBlank()
    }

    private fun onLoaded(url: String) {
        if (currentPage == 1 && totalPages == 1) {
            evaluate(GalleryUnlockScripts.DISCOVER_PAGES) { json ->
                totalPages = runCatching { JSONObject(json ?: "{}").optInt("pages", 1) }
                    .getOrDefault(1).coerceAtLeast(1)
                statusText = "第 1/$totalPages 页：展开图片中…"
                revealCurrent()
            }
        } else {
            statusText = "第 $currentPage/$totalPages 页：展开图片中…"
            revealCurrent()
        }
    }

    private fun revealCurrent() {
        if (!advancing.compareAndSet(false, true)) return
        evaluate(GalleryUnlockScripts.revealCurrent()) { json ->
            val items = runCatching { JSONObject(json ?: "{}").optJSONArray("items") }.getOrNull()
            var index = lastIndexBase
            if (items != null) {
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val standard = item.optString("url").takeIf { it.startsWith("https://") } ?: continue
                    val full = item.optString("full").takeIf { it.startsWith("https://") }
                    collected.putIfAbsent(index, standard to full)
                    index += 1
                }
            }
            lastIndexBase = index
            progress = if (totalPages <= 1) 1f else currentPage.toFloat() / totalPages
            if (currentPage >= totalPages) {
                finishWithResult()
            } else {
                currentPage += 1
                advancing.set(false)
                statusText = "第 $currentPage/$totalPages 页：加载中…"
                webView?.loadUrl("$albumUrl/$currentPage")
            }
        }
    }

    private fun evaluate(script: String, callback: (String?) -> Unit) {
        webView?.evaluateJavascript(script) { raw -> callback(decodeEvaluatedString(raw)) }
    }

    private fun finishWithResult() {
        val urls = collected.values.map { it.first }
        if (urls.isEmpty()) {
            failed = true
            statusText = "未能读取图片，请重试。"
            advancing.set(false)
            return
        }
        GalleryUnlockCache.put(
            UnlockedGallery(
                siteId = siteId,
                albumId = albumId,
                imageUrls = urls,
                originalUrls = collected.values.map { it.second },
            ),
        )
        setResult(RESULT_OK)
        finish()
    }

    private fun retry() {
        failed = false
        collected.clear()
        lastIndexBase = 0
        currentPage = 1
        totalPages = 1
        advancing.set(false)
        progress = 0f
        statusText = "正在重新打开图集…"
        webView?.loadUrl(albumUrl)
    }

    override fun onDestroy() {
        runCatching {
            webView?.stopLoading()
            webView?.destroy()
        }.onFailure { RavenLog.w(TAG, "unlock webview dispose failed") }
        webView = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "GalleryUnlock"
        private const val EXTRA_SITE_ID = "com.raven.app.extra.UNLOCK_SITE_ID"
        private const val EXTRA_ALBUM_URL = "com.raven.app.extra.UNLOCK_ALBUM_URL"

        fun createIntent(context: Context, siteId: SiteId, albumUrl: String): Intent =
            Intent(context, GalleryUnlockActivity::class.java)
                .putExtra(EXTRA_SITE_ID, siteId.value)
                .putExtra(EXTRA_ALBUM_URL, albumUrl)
    }
}
