package com.raven.app.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.AtomicFile
import android.util.Xml
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.net.UnknownHostException
import javax.net.SocketFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/**
 * Priority of a candidate network for the copy direct route. Only a validated, non-VPN network
 * with internet access may carry the direct route, and the order is ethernet, Wi-Fi, then mobile.
 * A lower value wins; null rejects the network.
 */
internal fun directNetworkPriority(
    vpn: Boolean,
    internet: Boolean,
    validated: Boolean,
    ethernet: Boolean,
    wifi: Boolean,
    cellular: Boolean,
): Int? {
    if (vpn || !internet || !validated) return null
    return when {
        ethernet -> 0
        wifi -> 1
        cellular -> 2
        else -> null
    }
}

/** A shared CDN name alone never grants permission to leave the system route. */
internal fun useCopyDirect(enabled: Boolean, id: SiteId?, url: HttpUrl): Boolean =
    enabled && CopyAppProtocol.supportsDirectRouting(id) &&
        url.isHttps && url.port == 443 && CopyAppProtocol.isDirectHost(url.host)

/** Android's Network owns both the resolver and the sockets. No process binding or global proxy changes. */
internal class CopyDirectNetwork(context: Context?, private val onRouteChanged: () -> Unit) {
    private val app = context?.applicationContext
    private val setting = app?.let { File(it.noBackupFilesDir, "copy_direct") }
    private val active = MutableStateFlow(app?.let(::readEnabled) == true)
    val enabled = active.asStateFlow()

    private val candidates = mutableMapOf<Network, Int>()
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var selected: Network? = null
    private var clients: NetworkBoundClients? = null

    @Synchronized
    fun setEnabled(value: Boolean) {
        if (value == active.value) return
        saveEnabled(value)
        active.value = value
        reset()
    }

    // Passively observe existing networks. Never bring up a mobile connection to satisfy a request.
    @Synchronized
    fun start(manager: ConnectivityManager) {
        if (callback != null) return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val observer = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (Build.VERSION.SDK_INT < 26) {
                    update(this, network, manager.getNetworkCapabilities(network))
                }
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                update(this, network, capabilities)
            }

            override fun onLost(network: Network) = update(this, network, null)
        }
        try {
            manager.registerNetworkCallback(request, observer)
            callback = observer
        } catch (error: RuntimeException) {
            RavenLog.w("CopyDirect", "无法监听直连网络", error)
        }
    }

    @Synchronized
    fun stop(manager: ConnectivityManager?) {
        val observer = callback ?: return
        callback = null
        candidates.clear()
        selected = null
        reset()
        try {
            manager?.unregisterNetworkCallback(observer)
        } catch (error: RuntimeException) {
            RavenLog.w("CopyDirect", "无法取消网络监听", error)
        }
    }

    @Synchronized
    private fun update(observer: ConnectivityManager.NetworkCallback, network: Network, caps: NetworkCapabilities?) {
        if (observer !== callback) return
        val priority = directNetworkPriority(
            vpn = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) != true,
            internet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            ethernet = caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true,
            wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
            cellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
        )
        if (priority == null) candidates.remove(network) else candidates[network] = priority
        val next = candidates.minByOrNull { it.value }?.key
        if (next == selected) return
        selected = next
        if (active.value) reset()
    }

    private fun reset() {
        clients?.close()
        clients = null
        onRouteChanged()
    }

    fun description(id: SiteId?, url: HttpUrl): String? {
        if (!useCopyDirect(active.value, id, url)) return null
        return if (selected == null) "拷贝直连 · 暂无可用网络" else "拷贝直连 · 不使用系统代理"
    }

    fun route(client: OkHttpClient, id: SiteId?, url: HttpUrl): OkHttpClient {
        if (!useCopyDirect(active.value, id, url)) return client
        return synchronized(this) {
            if (!active.value) return client
            val network = selected ?: throw IOException("拷贝直连不可用，请检查网络或关闭站点直连")
            val bound = clients ?: NetworkBoundClients(
                network.socketFactory, Dns { host -> network.getAllByName(host).toList() },
            ).also { clients = it }
            bound.clientFor(client)
        }
    }

    private fun readEnabled(context: Context): Boolean {
        val file = setting ?: return false
        try {
            if (file.exists()) return file.readText() == "true"
            val legacy = File(context.dataDir, "shared_prefs/device_network.xml")
            if (!legacy.exists() && !File("${legacy.path}.bak").exists()) return false
            val enabled = AtomicFile(legacy).openRead().use { input ->
                val parser = Xml.newPullParser()
                parser.setInput(input, "UTF-8")
                parser.nextTag()
                parser.require(XmlPullParser.START_TAG, null, "map")
                var direct = false
                while (parser.next() != XmlPullParser.END_DOCUMENT) {
                    if (parser.eventType == XmlPullParser.START_TAG && parser.depth == 2 && parser.name == "boolean" &&
                        parser.getAttributeValue(null, "name") == "copy_direct"
                    ) direct = parser.getAttributeValue(null, "value") == "true"
                }
                direct
            }
            if (saveEnabled(enabled) && !context.deleteSharedPreferences("device_network")) {
                RavenLog.w("CopyDirect", "Could not remove legacy network preferences")
            }
            return enabled
        } catch (error: IOException) {
            RavenLog.w("CopyDirect", "Cannot read direct routing setting", error)
        } catch (error: XmlPullParserException) {
            RavenLog.w("CopyDirect", "Invalid legacy network preferences", error)
        }
        return false
    }

    private fun saveEnabled(value: Boolean): Boolean {
        val file = setting ?: return false
        val temp = File("${file.path}.tmp")
        return try {
            temp.outputStream().use {
                it.write(value.toString().toByteArray())
                it.fd.sync()
            }
            if (!temp.renameTo(file)) throw IOException("Could not replace direct routing setting")
            true
        } catch (error: IOException) {
            temp.delete()
            RavenLog.w("CopyDirect", "Cannot persist direct routing setting", error)
            false
        }
    }
}

/**
 * Keeps a direct-route request inside the allow-listed hosts. A redirect that leaves the
 * allow-list stops the request instead of handing the next hop to the system route.
 */
internal class CopyDirectRouteGuard(private val closedProvider: () -> Boolean = { false }) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val id = request.tag(SiteRequestTag::class.java)?.siteId
        if (closedProvider() || !useCopyDirect(true, id, request.url)) throw IOException("拷贝直连请求范围无效")
        val response = chain.proceed(request)
        val next = if (response.isRedirect) response.header("Location")?.let(request.url::resolve) else null
        if (next != null && !useCopyDirect(true, id, next)) {
            response.close()
            throw IOException("拷贝直连不允许跳转至其他站点")
        }
        return response
    }
}

/** One client per existing variant for the lifetime of the selected physical network. */
internal class NetworkBoundClients(private val sockets: SocketFactory, resolver: Dns) {
    private val dns = Ipv4FirstDns(Dns { host ->
        if (!CopyAppProtocol.isDirectHost(host)) throw UnknownHostException("拷贝直连不支持此域名")
        resolver.lookup(host).filter(::isPublicAddress).ifEmpty { throw UnknownHostException(host) }
    })
    private val pool = ConnectionPool()
    private val variants = mutableMapOf<OkHttpClient, OkHttpClient>()
    @Volatile private var closed = false

    @Synchronized
    fun clientFor(base: OkHttpClient): OkHttpClient = variants.getOrPut(base) {
        base.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .socketFactory(sockets)
            .dns(dns)
            .connectionPool(pool)
            .cache(null)
            .followSslRedirects(false)
            .apply {
                // NativePublicHttp opens its own sockets and cannot inherit Network.getSocketFactory().
                interceptors().removeAll { it is PublicHttpTransport }
                interceptors().add(0) { chain ->
                    if (closed) throw IOException("拷贝直连网络已切换")
                    chain.proceed(chain.request())
                }
            }
            .addNetworkInterceptor(CopyDirectRouteGuard { closed })
            .build()
    }

    fun close() {
        closed = true
        pool.evictAll()
    }
}
