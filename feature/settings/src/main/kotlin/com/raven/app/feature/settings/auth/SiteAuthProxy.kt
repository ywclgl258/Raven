package com.raven.app.feature.settings.auth

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.ProxyInfo
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.network.NetworkMonitor
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.android.ext.android.getKoin

internal data class ResolvedWebProxy(
    val config: ProxyConfig?,
    val label: String,
    val proxyScheme: String? = null,
    val proxyHost: String? = null,
    val proxyPort: Int? = null,
) {
    fun sameEffectiveConfig(other: ResolvedWebProxy): Boolean {
        if (label != other.label ||
            proxyScheme != other.proxyScheme ||
            proxyHost != other.proxyHost ||
            proxyPort != other.proxyPort
        ) return false
        val left = config
        val right = other.config
        if (left == null || right == null) return left == null && right == null
        return left.proxyRules.map { it.schemeFilter to it.url } == right.proxyRules.map { it.schemeFilter to it.url } &&
            left.bypassRules == right.bypassRules
    }
}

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

internal fun javaProxyToWebConfig(proxy: Proxy): ResolvedWebProxy? {
    val scheme: String
    val prefix: String
    when (proxy.type()) {
        Proxy.Type.HTTP -> {
            scheme = "http"
            prefix = "系统代理"
        }
        Proxy.Type.SOCKS -> {
            scheme = "socks5"
            prefix = "系统 SOCKS"
        }
        else -> return null
    }
    val addr = proxy.address() as? InetSocketAddress ?: return null
    val host = addr.hostString?.trim()?.removeSurrounding("[", "]").orEmpty()
    val port = addr.port
    if (host.isEmpty() || port !in 1..65535) return null
    val literal = if (':' in host) "[$host]" else host
    val config = ProxyConfig.Builder().addProxyRule("$scheme://$literal:$port").build()
    return ResolvedWebProxy(
        config = config,
        label = "$prefix $host:$port",
        proxyScheme = scheme,
        proxyHost = host,
        proxyPort = port,
    )
}

internal fun resolveSystemWebProxy(
    defaultProxy: ProxyInfo?,
    linkProxy: ProxyInfo?,
    selectorProxy: Proxy?,
    vpnActive: Boolean,
): ResolvedWebProxy {
    fun fromProxyInfo(info: ProxyInfo): ResolvedWebProxy {
        val config = info.staticWebProxy()
        return if (config != null) {
            val host = info.host?.trim()?.removeSurrounding("[", "]").orEmpty()
            val port = info.port.takeIf { it in 1..65535 }
            val label = if (host.isNotEmpty() && port != null) "系统代理 $host:$port" else "系统代理"
            ResolvedWebProxy(
                config = config,
                label = label,
                proxyScheme = "http",
                proxyHost = host.takeIf { it.isNotEmpty() },
                proxyPort = port,
            )
        } else {
            ResolvedWebProxy(config = null, label = "系统 PAC")
        }
    }
    if (defaultProxy != null) return fromProxyInfo(defaultProxy)
    if (linkProxy != null) return fromProxyInfo(linkProxy)
    if (selectorProxy != null) {
        javaProxyToWebConfig(selectorProxy)?.let { return it }
    }
    return if (vpnActive) {
        ResolvedWebProxy(config = null, label = "系统 VPN")
    } else {
        ResolvedWebProxy(config = null, label = "系统网络")
    }
}

internal fun querySystemWebProxy(
    connectivity: ConnectivityManager?,
    targetUrl: String?,
): ResolvedWebProxy {
    val defaultProxy = runCatching { connectivity?.defaultProxy }.getOrNull()
    val activeNetwork = runCatching { connectivity?.activeNetwork }.getOrNull()
    val linkProxy = runCatching { activeNetwork?.let { connectivity?.getLinkProperties(it)?.httpProxy } }.getOrNull()
    val vpnActive = runCatching {
        activeNetwork?.let { connectivity?.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true
    }.getOrDefault(false)
    val selectorProxy = runCatching {
        val uri = URI(targetUrl?.takeIf { it.isNotBlank() } ?: "https://example.invalid/")
        ProxySelector.getDefault()?.select(uri)?.firstOrNull()
    }.getOrNull()
    return resolveSystemWebProxy(defaultProxy, linkProxy, selectorProxy, vpnActive)
}

internal fun SiteAuthSession.systemProxyLabels(): Flow<String> {
    val connectivity = activity.getSystemService(ConnectivityManager::class.java)
    val targetUrl = challengePolicy?.startUrl ?: authMode?.loginUrl
    val changes = activity.getKoin().getOrNull<NetworkMonitor>()?.routeEpoch ?: flowOf(0L)
    return changes.map { withContext(dispatchers.io) { querySystemWebProxy(connectivity, targetUrl) } }
        .distinctUntilChanged { old, new -> old.sameEffectiveConfig(new) }
        .map { webProxy.apply(it) }
}

internal object SystemProxyProperties {
    internal val MANAGED_KEYS = listOf(
        "proxySet",
        "proxyHost",
        "proxyPort",
        "http.proxyHost",
        "http.proxyPort",
        "https.proxyHost",
        "https.proxyPort",
        "socksProxyHost",
        "socksProxyPort",
    )

    private var snapshot: Map<String, String?>? = null

    @Synchronized
    fun apply(scheme: String, host: String, port: Int) {
        if (snapshot == null) {
            snapshot = MANAGED_KEYS.associateWith { System.getProperty(it) }
        }
        val portText = port.toString()
        System.setProperty("proxySet", "true")
        System.setProperty("proxyHost", host)
        System.setProperty("proxyPort", portText)
        if (scheme.startsWith("socks", ignoreCase = true)) {
            System.setProperty("socksProxyHost", host)
            System.setProperty("socksProxyPort", portText)
            System.clearProperty("http.proxyHost")
            System.clearProperty("http.proxyPort")
            System.clearProperty("https.proxyHost")
            System.clearProperty("https.proxyPort")
        } else {
            System.setProperty("http.proxyHost", host)
            System.setProperty("http.proxyPort", portText)
            System.setProperty("https.proxyHost", host)
            System.setProperty("https.proxyPort", portText)
            System.clearProperty("socksProxyHost")
            System.clearProperty("socksProxyPort")
        }
    }

    @Synchronized
    fun restore() {
        val saved = snapshot ?: return
        snapshot = null
        saved.forEach { (key, value) ->
            if (value == null) System.clearProperty(key) else System.setProperty(key, value)
        }
    }
}

/** WebKit overrides are process-wide. Only the exclusive visible auth owner may hold one. */
internal class SiteAuthProxy {
    private var active: ProxyController? = null
    private val executor = Executor { it.run() }

    suspend fun apply(proxy: ProxyInfo?): String =
        apply(resolveSystemWebProxy(defaultProxy = proxy, linkProxy = null, selectorProxy = null, vpnActive = false))

    suspend fun apply(resolved: ResolvedWebProxy): String {
        val host = resolved.proxyHost
        val port = resolved.proxyPort
        val hasSystemProps = if (!host.isNullOrBlank() && port != null && port in 1..65535) {
            runCatching {
                SystemProxyProperties.apply(resolved.proxyScheme ?: "http", host, port)
            }.onFailure { error ->
                RavenLog.w("SiteAuth", "Unable to set system proxy properties (${error.javaClass.simpleName})")
            }.isSuccess
        } else {
            runCatching { SystemProxyProperties.restore() }
            false
        }
        val config = resolved.config
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            val result = runCatching {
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
            if (result.isFailure) {
                val error = result.exceptionOrNull()
                if (hasSystemProps) {
                    RavenLog.w("SiteAuth", "ProxyController failed, falling back to system properties (${error?.javaClass?.simpleName})")
                } else {
                    throw (error ?: IllegalStateException("ProxyController override failed"))
                }
            }
        }
        return resolved.label
    }

    fun release() {
        val controller = active
        active = null
        try {
            if (controller != null) {
                controller.clearProxyOverride(executor) {}
            }
        } catch (error: RuntimeException) {
            RavenLog.w("SiteAuth", "Unable to restore WebView proxy (${error.javaClass.simpleName})")
        } finally {
            runCatching { SystemProxyProperties.restore() }
        }
    }
}
