package com.raven.app.feature.settings.lansync

import android.content.Context
import android.net.wifi.WifiManager
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.security.LanSyncCrypto
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** LAN peer discovery used by [LanSyncViewModel]. */
interface LanSyncDiscoveryBridge {
    val peers: StateFlow<List<DiscoveredLanPeer>>
    val localAddresses: StateFlow<List<String>>

    fun start(
        scope: CoroutineScope,
        localDeviceId: String,
        localDeviceName: String,
        appVersion: String,
        tcpPort: Int,
    )

    fun refreshNow()

    fun stop()
}

/** Runs both mDNS and UDP discovery and publishes their merged peer list. */
class AndroidLanSyncDiscoveryBridge(
    context: Context,
    private val dispatchers: AppDispatchers,
    private val clock: () -> Long = System::currentTimeMillis,
) : LanSyncDiscoveryBridge {
    private val appContext = context.applicationContext
    private val _peers = MutableStateFlow<List<DiscoveredLanPeer>>(emptyList())
    override val peers: StateFlow<List<DiscoveredLanPeer>> = _peers.asStateFlow()

    private val _localAddresses = MutableStateFlow<List<String>>(emptyList())
    override val localAddresses: StateFlow<List<String>> = _localAddresses.asStateFlow()

    private val lock = Any()
    private val discoveredMap = ConcurrentHashMap<String, DiscoveredLanPeer>()
    private val udp = LanSyncUdpDiscovery(dispatchers) { beacon, host ->
        upsertDiscoveredPeer(beacon, host, LanDiscoverySource.UDP_BROADCAST)
    }
    private val nsd = LanSyncNsdDiscovery(
        context = appContext,
        onPeerFound = { beacon, host -> upsertDiscoveredPeer(beacon, host, LanDiscoverySource.NSD) },
        onServiceLost = ::removeNsdPeer,
    )
    private var multicastLock: WifiManager.MulticastLock? = null
    private var pruneJob: Job? = null

    override fun start(
        scope: CoroutineScope,
        localDeviceId: String,
        localDeviceName: String,
        appVersion: String,
        tcpPort: Int,
    ) {
        stop()
        discoveredMap.clear()
        _peers.value = emptyList()
        updateLocalAddresses()

        val local = LanSyncBeacon(deviceId = localDeviceId, deviceName = localDeviceName, appVersion = appVersion, tcpPort = tcpPort)
        acquireMulticastLock()
        udp.start(scope, local)
        nsd.start(local)
        startStalePeerPruner(scope)
    }

    override fun refreshNow() {
        updateLocalAddresses()
        udp.refreshNow()
    }

    override fun stop() {
        val (pruner, wifiLock) = synchronized(lock) {
            val resources = pruneJob to multicastLock
            pruneJob = null
            multicastLock = null
            resources
        }
        pruner?.cancel()
        udp.stop()
        nsd.stop()
        runCatching { if (wifiLock?.isHeld == true) wifiLock.release() }
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val created = wifiManager.createMulticastLock("raven-lan-sync")
            created.setReferenceCounted(false)
            created.acquire()
            synchronized(lock) { multicastLock = created }
        }
    }

    private fun startStalePeerPruner(scope: CoroutineScope) {
        synchronized(lock) {
            pruneJob = scope.launch(dispatchers.io) {
                while (isActive) {
                    delay(PRUNE_INTERVAL_MS)
                    pruneStalePeers()
                    updateLocalAddresses()
                }
            }
        }
    }

    private fun pruneStalePeers() {
        val cutoff = clock() - PEER_TTL_MS
        if (discoveredMap.entries.removeAll { (_, peer) -> peer.lastSeenAtMs < cutoff }) publishPeers()
    }

    private fun removeNsdPeer(serviceName: String) {
        val removed = discoveredMap.entries.removeAll { (_, peer) ->
            peer.source == LanDiscoverySource.NSD &&
                (ravenNsdServiceName(peer.deviceId) == serviceName || peer.deviceName == serviceName)
        }
        if (removed) publishPeers()
    }

    private fun upsertDiscoveredPeer(beacon: LanSyncBeacon, host: String, source: LanDiscoverySource) {
        if (!LanSyncAddressValidator.isAllowedLanIpv4(host) || beacon.tcpPort !in 1024..65535) return
        val now = clock()
        val existing = discoveredMap[beacon.deviceId]
        val resolvedSource = if (existing?.source == LanDiscoverySource.NSD && source == LanDiscoverySource.UDP_BROADCAST) {
            LanDiscoverySource.NSD
        } else {
            source
        }
        discoveredMap[beacon.deviceId] = DiscoveredLanPeer(
            deviceId = beacon.deviceId,
            deviceName = beacon.deviceName.trim().take(32).ifBlank { "Raven 设备" },
            host = host,
            port = beacon.tcpPort,
            appVersion = beacon.appVersion.trim().take(32),
            fingerprint = LanSyncCrypto.deviceFingerprint(beacon.deviceId),
            source = resolvedSource,
            lastSeenAtMs = now,
        )
        publishPeers()
    }

    private fun publishPeers() {
        _peers.value = discoveredMap.values
            .sortedWith(compareBy<DiscoveredLanPeer> { it.deviceName }.thenBy { it.host })
    }

    private fun updateLocalAddresses() {
        _localAddresses.value = LanSyncAddressValidator.enumerateLocalLanIpv4Addresses()
    }

    companion object {
        private const val PRUNE_INTERVAL_MS: Long = 3_000L
        private const val PEER_TTL_MS: Long = 12_000L
    }
}
