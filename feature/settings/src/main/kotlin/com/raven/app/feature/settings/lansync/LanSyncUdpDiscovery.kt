package com.raven.app.feature.settings.lansync

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "LanSyncUdpDiscovery"
private const val ANNOUNCE_INTERVAL_MS = 2_500L

internal class LanSyncUdpDiscovery(
    private val dispatchers: AppDispatchers,
    private val onPeerFound: (LanSyncBeacon, String) -> Unit,
) {
    private class Session {
        val refresh = Channel<Unit>(Channel.CONFLATED)
        var binding: LanUdpBinding? = null
        lateinit var job: Job
    }

    private val lock = Any()
    private var active: Session? = null

    fun start(scope: CoroutineScope, local: LanSyncBeacon) = synchronized(lock) {
        stop()
        val session = Session()
        active = session
        session.job = scope.launch(dispatchers.io) {
            try {
                LanUdpBinding.bind(local).use { binding ->
                    synchronized(lock) {
                        if (active !== session || !isActive) return@launch
                        session.binding = binding
                    }
                    discover(session, binding)
                }
            } catch (error: IOException) {
                if (isActive) RavenLog.w(TAG, "UDP discovery stopped", error)
            } finally {
                synchronized(lock) { if (active === session) active = null }
            }
        }
    }

    private suspend fun discover(session: Session, binding: LanUdpBinding) = coroutineScope {
        launch {
            var probe = true
            while (isActive) {
                val targets = LanSyncAddressValidator.enumerateBroadcastAddresses().mapNotNull { it.hostAddress }
                if (targets.isNotEmpty()) binding.announce(probe, targets)
                probe = withTimeoutOrNull(ANNOUNCE_INTERVAL_MS) { session.refresh.receive() } != null
            }
        }
        while (isActive) {
            val peer = binding.poll() ?: continue
            if (isActive) onPeerFound(peer.beacon, peer.host)
        }
    }

    fun refreshNow() {
        synchronized(lock) { active?.refresh?.trySend(Unit) }
    }

    fun stop() {
        val session = synchronized(lock) { active.also { active = null } } ?: return
        session.job.cancel()
        session.binding?.close()
    }
}

internal class LanUdpBinding private constructor(private val id: Int, val localPort: Int) : Closeable {
    private val closed = AtomicBoolean()

    data class Peer(val beacon: LanSyncBeacon, val host: String)

    fun poll(): Peer? {
        val reply = NativeLanSync.pollDiscovery(id)
        if (reply.status == 2) return null
        if (reply.status != 0) throw IOException("局域网设备发现已停止")
        val peer = reply.requireValue()
        return Peer(LanSyncJson.codec.decodeFromString(LanSyncBeacon.serializer(), peer.beacon), peer.host)
    }

    fun announce(probe: Boolean, targets: List<String>) {
        val destinations = targets.take(32)
        val status = if (probe) NativeLanSync.probe(id, destinations).status
        else NativeLanSync.announce(id, destinations).status
        if (status != 0 && !closed.get()) RavenLog.w(TAG, "UDP announcement failed (status=$status)")
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val status = NativeLanSync.stopDiscovery(id).status
            if (status != 0) RavenLog.w(TAG, "UDP discovery close failed (status=$status)")
        }
    }

    companion object {
        fun bind(local: LanSyncBeacon, loopback: Boolean = false): LanUdpBinding {
            val reply = NativeLanSync.bindDiscovery(loopback, local.encode())
            if (reply.status != 0) throw IOException("无法开启局域网设备发现")
            val binding = reply.requireValue()
            return LanUdpBinding(binding.handle, binding.port)
        }
    }
}
