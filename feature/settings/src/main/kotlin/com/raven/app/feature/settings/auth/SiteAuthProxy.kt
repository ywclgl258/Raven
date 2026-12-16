package com.raven.app.feature.settings.auth

import android.net.ConnectivityManager
import android.net.ProxyInfo
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.network.NetworkMonitor
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.android.ext.android.getKoin

/** PAC must continue resolving per URL, including the separate verification frame. */
internal fun ProxyInfo.staticWebProxy(): ProxyConfig? {
    if (pacFileUrl.toString().isNotBlank()) return null
    val address = requireNotNull(host).trim().removeSurrounding("[", "]")
    require(address.isNotEmpty() && port in 1..65535)
    val literal = if (':' in address) "[$address]" else address
    val builder = ProxyConfig.Builder().addProxyRule("http://$literal:$port")
    exclusionList.map(String::trim).filter(String::isNotEmpty).forEach(builder::addBypassRule)
    return builder.build()
}

internal fun SiteAuthSession.systemProxyLabels(): Flow<String> {
    val connectivity = activity.getSystemService(ConnectivityManager::class.java)
    val changes = activity.getKoin().getOrNull<NetworkMonitor>()?.routeEpoch ?: flowOf(0L)
    return changes.map { withContext(dispatchers.io) { connectivity?.defaultProxy } }
        .distinctUntilChanged()
        .map { webProxy.apply(it) }
}

/** WebKit overrides are process-wide. Only the exclusive visible auth owner may hold one. */
internal class SiteAuthProxy {
    private var active: ProxyController? = null
    private val executor = Executor { it.run() }

    suspend fun apply(proxy: ProxyInfo?): String {
        val config = proxy?.staticWebProxy()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            val controller = ProxyController.getInstance()
            val applied = CompletableDeferred<Unit>()
            val done = Runnable { applied.complete(Unit) }
            if (config != null) {
                active = controller
                controller.setProxyOverride(config, executor, done)
            } else {
                controller.clearProxyOverride(executor, done)
                active = null
            }
            check(withTimeoutOrNull(5_000) { applied.await() } != null)
        }
        return when {
            proxy == null -> "系统网络"
            config == null -> "系统 PAC"
            else -> "系统代理"
        }
    }

    fun release() {
        val controller = active ?: return
        active = null
        try {
            controller.clearProxyOverride(executor) {}
        } catch (error: RuntimeException) {
            RavenLog.w("SiteAuth", "Unable to restore WebView proxy (${error.javaClass.simpleName})")
        }
    }
}
