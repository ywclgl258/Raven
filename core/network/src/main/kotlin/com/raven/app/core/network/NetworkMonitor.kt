package com.raven.app.core.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Proxy as AndroidProxy
import android.os.Build
import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.log.RavenLog
import java.io.File
import java.io.IOException
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

data class NetworkConnectivity(val isConnected: Boolean, val isMetered: Boolean)

/**
 * Observes OS default network and system proxy changes via [ConnectivityManager.NetworkCallback]
 * and `PROXY_CHANGE_ACTION`.
 *
 * On any route/network/proxy transition:
 * 1. Evicts idle connections from the shared [ConnectionPool] so new requests honor the new route.
 * 2. Increments [routeEpoch] monotonically so route-keyed caches (e.g. `MirrorLeaseRouter`) invalidate.
 * 3. Publishes the connected and metered flags together in [connectivity].
 */
class NetworkMonitor(
    private val context: Context?,
    private val proxySelector: SystemProxySelector,
    private val connectionPool: ConnectionPool,
) {
    private val stateLock = Any()
    private val started = AtomicBoolean(false)
    private val invalidationListeners = CopyOnWriteArrayList<() -> Unit>()

    private val _routeEpoch = MutableStateFlow(0L)
    val routeEpoch: StateFlow<Long> = _routeEpoch.asStateFlow()
    internal val copyNetwork = CopyDirectNetwork(context) {
        synchronized(stateLock) { _routeEpoch.value += 1L }
    }
    val copyDirectEnabled get() = copyNetwork.enabled
    fun setCopyDirectEnabled(enabled: Boolean) = copyNetwork.setEnabled(enabled)

    private val backupCdnFile = context?.applicationContext?.let { File(it.noBackupFilesDir, "backup_media_cdn") }
    private val _backupMediaCdnEnabled = MutableStateFlow(readBackupMediaCdn())
    val backupMediaCdnEnabled: StateFlow<Boolean> = _backupMediaCdnEnabled.asStateFlow()

    fun setBackupMediaCdnEnabled(enabled: Boolean) {
        if (enabled == _backupMediaCdnEnabled.value) return
        saveBackupMediaCdn(enabled)
        _backupMediaCdnEnabled.value = enabled
        invalidateRoute()
    }

    private fun readBackupMediaCdn(): Boolean {
        val file = backupCdnFile ?: return false
        return runCatching { file.exists() && file.readText() == "true" }.getOrDefault(false)
    }

    private fun saveBackupMediaCdn(value: Boolean) {
        val file = backupCdnFile ?: return
        val temp = File("${file.path}.tmp")
        runCatching {
            temp.outputStream().use {
                it.write(value.toString().toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            if (!temp.renameTo(file)) throw IOException("Could not replace backup media CDN setting")
        }.onFailure { error ->
            temp.delete()
            RavenLog.w("NetworkMonitor", "Cannot persist backup media CDN setting", error)
        }
    }

    private val _connectivity = MutableStateFlow(NetworkConnectivity(isConnected = true, isMetered = false))
    val connectivity: StateFlow<NetworkConnectivity> = _connectivity.asStateFlow()
    val isMetered: StateFlow<Boolean> = observeFlag(NetworkConnectivity::isMetered)
    val isConnected: StateFlow<Boolean> = observeFlag(NetworkConnectivity::isConnected)

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private fun observeFlag(select: (NetworkConnectivity) -> Boolean): StateFlow<Boolean> =
        object : StateFlow<Boolean> {
            override val value: Boolean get() = select(connectivity.value)
            override val replayCache: List<Boolean> get() = listOf(value)

            override suspend fun collect(collector: FlowCollector<Boolean>): Nothing {
                var previous: Boolean? = null
                return connectivity.collect(FlowCollector { snapshot ->
                    val flag = select(snapshot)
                    if (flag != previous) {
                        previous = flag
                        collector.emit(flag)
                    }
                })
            }
        }

    @Volatile
    private var activeNetworkHandle: Long? = null

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var proxyReceiver: BroadcastReceiver? = null

    init {
        refreshInitialState()
    }

    /**
     * Registers Android network & proxy callbacks idempotently. Safe to call from `Application.onCreate()`.
     */
    fun start(scope: ApplicationScope) {
        val appContext = context?.applicationContext ?: return
        if (!started.compareAndSet(false, true)) return

        val cm = runCatching { appContext.getSystemService(ConnectivityManager::class.java) }.getOrNull()
        if (cm != null) {
            copyNetwork.start(cm)
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
                    val metered = caps?.let { !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }
                        ?: true
                    onDefaultNetworkAvailable(network.networkHandle, metered, caps?.linkDownstreamBandwidthKbps ?: 0)
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    val metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    onCapabilitiesChanged(network.networkHandle, metered, capabilities.linkDownstreamBandwidthKbps)
                }

                override fun onLost(network: Network) {
                    onDefaultNetworkLost(network.networkHandle)
                }
            }
            val registered = runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
            if (registered) {
                networkCallback = callback
            }
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                // Closing an idle TLS socket can write a close_notify record.
                val pending = goAsync()
                scope.launch(scope.dispatchers.io) { onProxyChanged() }
                    .invokeOnCompletion { pending.finish() }
            }
        }
        val filter = IntentFilter(AndroidProxy.PROXY_CHANGE_ACTION)
        val registeredReceiver = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION", "UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(receiver, filter)
            }
        }.isSuccess
        if (registeredReceiver) {
            proxyReceiver = receiver
        }
    }

    fun stop() {
        val appContext = context?.applicationContext ?: return
        if (!started.compareAndSet(true, false)) return
        NativeHttpBridge.setMeteredDownlink(0)
        val cm = runCatching { appContext.getSystemService(ConnectivityManager::class.java) }.getOrNull()
        copyNetwork.stop(cm)
        networkCallback?.let { cb ->
            runCatching { cm?.unregisterNetworkCallback(cb) }
            networkCallback = null
        }
        proxyReceiver?.let { receiver ->
            runCatching { appContext.unregisterReceiver(receiver) }
            proxyReceiver = null
        }
    }

    fun addRouteInvalidationListener(listener: () -> Unit) {
        invalidationListeners.add(listener)
    }

    fun removeRouteInvalidationListener(listener: () -> Unit) {
        invalidationListeners.remove(listener)
    }

    /**
     * Route identity combining active network handle, monotonic [routeEpoch], and per-URL system
     * proxy decisions so [com.raven.app.core.sitespi.MirrorLeaseRouter] re-probes on any change.
     */
    fun currentRouteKey(urls: List<String> = emptyList()): String {
        val handle = queryCurrentNetworkHandle() ?: activeNetworkHandle
        val proxyDescriptions = urls.map { raw ->
            val uri = raw.toHttpUrlOrNull()?.toUri() ?: runCatching { URI(raw) }.getOrNull()
            if (uri != null) proxySelector.describeOrError(uri) else "invalid-uri"
        }
        return listOf(handle, _routeEpoch.value, proxyDescriptions).toString()
    }

    fun invalidateRoute() {
        synchronized(stateLock) {
            _routeEpoch.value += 1L
        }
        connectionPool.evictAll()
        NativeHttpBridge.evictIdle()
        NativePublicHttp.evictIdle()
        invalidationListeners.forEach { listener -> runCatching { listener() } }
    }

    internal fun onDefaultNetworkAvailable(networkHandle: Long?, metered: Boolean, downlinkKbps: Int = 0) {
        val changed = synchronized(stateLock) {
            val routeChanged = networkHandle == null || networkHandle != activeNetworkHandle
            activeNetworkHandle = networkHandle
            NativeHttpBridge.setMeteredDownlink(if (metered) downlinkKbps else 0)
            _connectivity.value = NetworkConnectivity(isConnected = true, isMetered = metered)
            routeChanged
        }
        if (changed) {
            invalidateRoute()
        }
    }

    internal fun onCapabilitiesChanged(networkHandle: Long?, metered: Boolean, downlinkKbps: Int = 0) {
        synchronized(stateLock) {
            if (networkHandle == activeNetworkHandle && _connectivity.value.isConnected) {
                NativeHttpBridge.setMeteredDownlink(if (metered) downlinkKbps else 0)
                _connectivity.value = NetworkConnectivity(isConnected = true, isMetered = metered)
            }
        }
    }

    internal fun onDefaultNetworkLost(networkHandle: Long?) {
        val changed = synchronized(stateLock) {
            if (networkHandle != null && activeNetworkHandle != null && networkHandle != activeNetworkHandle) {
                false
            } else {
                activeNetworkHandle = null
                NativeHttpBridge.setMeteredDownlink(0)
                _connectivity.value = _connectivity.value.copy(isConnected = false)
                true
            }
        }
        if (changed) {
            invalidateRoute()
        }
    }

    internal fun onProxyChanged() {
        invalidateRoute()
    }

    private fun refreshInitialState() {
        val cm = runCatching { context?.applicationContext?.getSystemService(ConnectivityManager::class.java) }.getOrNull()
            ?: return
        runCatching {
            val active = cm.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            val metered = caps?.let { !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }
                ?: cm.isActiveNetworkMetered
            activeNetworkHandle = active?.networkHandle
            NativeHttpBridge.setMeteredDownlink(if (metered) caps?.linkDownstreamBandwidthKbps ?: 0 else 0)
            _connectivity.value = NetworkConnectivity(isConnected = active != null, isMetered = metered)
        }
    }

    private fun queryCurrentNetworkHandle(): Long? {
        val cm = runCatching { context?.applicationContext?.getSystemService(ConnectivityManager::class.java) }.getOrNull()
            ?: return null
        return runCatching { cm.activeNetwork?.networkHandle }.getOrNull()
    }
}
