package com.raven.app.feature.settings.lansync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import java.net.Inet4Address
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

internal fun ravenNsdServiceName(deviceId: String): String = "Raven-${deviceId.take(6)}"

/** Owns Android DNS-SD service registration, discovery and resolution. */
internal class LanSyncNsdDiscovery(
    private val context: Context,
    private val onPeerFound: (LanSyncBeacon, String) -> Unit,
    private val onServiceLost: (String) -> Unit,
) {
    private val lock = Any()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolvingLegacy = false
    private var localDeviceId = ""
    private var registeredServiceName = ""

    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var callbackExecutor: ExecutorService? = null
    private val activeInfoCallbacks = ArrayList<NsdManager.ServiceInfoCallback>()

    fun start(local: LanSyncBeacon) {
        val manager = runCatching { context.getSystemService(Context.NSD_SERVICE) as? NsdManager }.getOrNull() ?: return
        synchronized(lock) {
            nsdManager = manager
            localDeviceId = local.deviceId
        }
        val preferredServiceName = ravenNsdServiceName(local.deviceId)
        register(manager, preferredServiceName, local)
        discover(manager, preferredServiceName)
    }

    fun stop() {
        val manager: NsdManager?
        val registered: NsdManager.RegistrationListener?
        val discovered: NsdManager.DiscoveryListener?
        val infoCallbacks: List<NsdManager.ServiceInfoCallback>
        val executor: ExecutorService?
        synchronized(lock) {
            manager = nsdManager
            nsdManager = null
            registered = registrationListener
            registrationListener = null
            discovered = discoveryListener
            discoveryListener = null
            infoCallbacks = activeInfoCallbacks.toList()
            activeInfoCallbacks.clear()
            executor = callbackExecutor
            callbackExecutor = null
            resolveQueue.clear()
            resolvingLegacy = false
        }
        if (manager != null) {
            unregisterInfoCallbacks(manager, infoCallbacks)
            discovered?.let { listener -> runCatching { manager.stopServiceDiscovery(listener) } }
            registered?.let { listener -> runCatching { manager.unregisterService(listener) } }
        }
        runCatching { executor?.shutdownNow() }
    }

    private fun unregisterInfoCallbacks(manager: NsdManager, callbacks: List<NsdManager.ServiceInfoCallback>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        for (callback in callbacks) runCatching { manager.unregisterServiceInfoCallback(callback) }
    }

    private fun register(manager: NsdManager, preferredServiceName: String, local: LanSyncBeacon) {
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                synchronized(lock) { registeredServiceName = serviceInfo.serviceName }
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = preferredServiceName
            serviceType = LanSyncConstants.NSD_SERVICE_TYPE
            setPort(local.tcpPort)
            setAttribute("v", PROTOCOL_VERSION.toString())
            setAttribute("id", local.deviceId)
            setAttribute("name", local.deviceName)
            setAttribute("app", local.appVersion)
        }
        val executor = Executors.newSingleThreadExecutor()
        synchronized(lock) {
            registrationListener = listener
            callbackExecutor = executor
        }
        runCatching { manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun discover(manager: NsdManager, preferredServiceName: String) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(found: NsdServiceInfo) {
                if (!found.serviceType.contains("raven-sync", ignoreCase = true)) return
                val currentRegName = synchronized(lock) { registeredServiceName }
                if (found.serviceName == preferredServiceName || found.serviceName == currentRegName) return
                resolveDiscoveredService(found)
            }

            override fun onServiceLost(lost: NsdServiceInfo) = this@LanSyncNsdDiscovery.onServiceLost(lost.serviceName)

            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        synchronized(lock) { discoveryListener = listener }
        runCatching {
            manager.discoverServices(LanSyncConstants.NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun resolveDiscoveredService(serviceInfo: NsdServiceInfo) {
        val manager = synchronized(lock) { nsdManager } ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            registerServiceInfoCallback(manager, serviceInfo)
        } else {
            val startImmediately = synchronized(lock) {
                if (resolveQueue.size < 32) resolveQueue.addLast(serviceInfo)
                if (resolvingLegacy) false else {
                    resolvingLegacy = true
                    true
                }
            }
            if (startImmediately) drainNextLegacyResolve()
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerServiceInfoCallback(manager: NsdManager, serviceInfo: NsdServiceInfo) {
        val exec = synchronized(lock) { callbackExecutor } ?: return
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit

            override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
                val host = updatedInfo.hostAddresses
                    .filterIsInstance<Inet4Address>()
                    .mapNotNull { it.hostAddress }
                    .firstOrNull { LanSyncAddressValidator.isAllowedLanIpv4(it) } ?: return
                handleResolvedNsdInfo(updatedInfo, host)
            }

            override fun onServiceLost() = Unit
            override fun onServiceInfoCallbackUnregistered() = Unit
        }
        val registered = runCatching {
            manager.registerServiceInfoCallback(serviceInfo, exec, callback)
            true
        }.getOrDefault(false)
        if (registered) synchronized(lock) { activeInfoCallbacks.add(callback) }
    }

    @Suppress("DEPRECATION")
    private fun drainNextLegacyResolve() {
        val (manager, nextInfo) = synchronized(lock) {
            val mgr = nsdManager
            val next = resolveQueue.removeFirstOrNull()
            if (mgr == null || next == null) {
                resolvingLegacy = false
                return
            }
            mgr to next
        }
        runCatching {
            manager.resolveService(
                nextInfo,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        drainNextLegacyResolve()
                    }

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val host = resolved.host?.hostAddress.orEmpty()
                        if (LanSyncAddressValidator.isAllowedLanIpv4(host)) handleResolvedNsdInfo(resolved, host)
                        drainNextLegacyResolve()
                    }
                },
            )
        }.onFailure { drainNextLegacyResolve() }
    }

    private fun handleResolvedNsdInfo(info: NsdServiceInfo, host: String) {
        val attrs = info.attributes
        if (attrs["v"]?.toString(Charsets.UTF_8)?.toIntOrNull() != PROTOCOL_VERSION) return
        val deviceId = attrs["id"]?.toString(Charsets.UTF_8)?.trim().orEmpty()
        val selfId = synchronized(lock) { localDeviceId }
        if (!isValidLanDeviceId(deviceId) || deviceId == selfId) return
        val port = info.port
        if (port !in 1024..65535) return
        val name = attrs["name"]?.toString(Charsets.UTF_8)?.trim()?.takeIf { it.isNotEmpty() } ?: info.serviceName
        val app = attrs["app"]?.toString(Charsets.UTF_8)?.trim().orEmpty()
        onPeerFound(LanSyncBeacon(deviceId = deviceId, deviceName = name, appVersion = app, tcpPort = port), host)
    }
}
