package com.raven.app.feature.settings.lansync

import com.raven.app.core.common.AppDispatchers
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class LanSyncUdpDiscovery(
    private val dispatchers: AppDispatchers,
    private val onPeerFound: (LanSyncBeacon, String) -> Unit,
) {
    private class Session(
        val scope: CoroutineScope,
        val local: LanSyncBeacon,
        val socket: DatagramSocket,
    ) {
        var receiveJob: Job? = null
        var announceJob: Job? = null
    }

    private val lock = Any()
    private var active: Session? = null

    fun start(scope: CoroutineScope, local: LanSyncBeacon) {
        val socket = openSocket() ?: return
        val session = Session(scope, local, socket)
        synchronized(lock) {
            active = session
            session.receiveJob = startReceiver(session)
            session.announceJob = startAnnouncer(session)
        }
    }

    fun refreshNow() {
        val session = synchronized(lock) { active } ?: return
        session.scope.launch(dispatchers.io) { probeAndAnnounce(session) }
    }

    fun stop() {
        val session = synchronized(lock) { active.also { active = null } } ?: return
        session.receiveJob?.cancel()
        session.announceJob?.cancel()
        runCatching { session.socket.close() }
    }

    private fun openSocket(): DatagramSocket? = runCatching {
        DatagramSocket(null).apply {
            reuseAddress = true
            broadcast = true
            soTimeout = UDP_SOCKET_TIMEOUT_MS
            bind(InetSocketAddress(LanSyncConstants.UDP_DISCOVERY_PORT))
        }
    }.getOrElse {
        // Fall back to an ephemeral port if the discovery port is already held.
        runCatching {
            DatagramSocket().apply {
                broadcast = true
                soTimeout = UDP_SOCKET_TIMEOUT_MS
            }
        }.getOrNull()
    }

    private fun startReceiver(session: Session): Job = session.scope.launch(dispatchers.io) {
        val buffer = ByteArray(LanSyncBeacon.MAX_BEACON_BYTES)
        val socket = session.socket
        while (isActive && !socket.isClosed) {
            try {
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                handlePacket(session, packet)
            } catch (_: SocketTimeoutException) {
                continue
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: IOException) {
                break
            }
        }
    }

    private fun handlePacket(session: Session, packet: DatagramPacket) {
        val senderIp = packet.address?.hostAddress.orEmpty()
        if (!LanSyncAddressValidator.isAllowedLanIpv4(senderIp)) return
        val beacon = LanSyncBeacon.decode(packet.data, packet.length) ?: return
        if (beacon.deviceId == session.local.deviceId) return
        if (beacon.kind == LanSyncBeacon.KIND_PROBE) {
            if (!session.socket.isClosed) send(session.socket, session.local.encode(), packet.address)
        } else {
            onPeerFound(beacon, senderIp)
        }
    }

    private fun startAnnouncer(session: Session): Job = session.scope.launch(dispatchers.io) {
        probeAndAnnounce(session)
        while (isActive && !session.socket.isClosed) {
            delay(ANNOUNCE_INTERVAL_MS)
            broadcast(session, LanSyncBeacon.KIND_ANNOUNCE)
        }
    }

    private fun probeAndAnnounce(session: Session) {
        broadcast(session, LanSyncBeacon.KIND_PROBE)
        broadcast(session, LanSyncBeacon.KIND_ANNOUNCE)
    }

    private fun broadcast(session: Session, kind: String) {
        if (session.socket.isClosed) return
        val payload = session.local.copy(kind = kind).encode()
        for (target in LanSyncAddressValidator.enumerateBroadcastAddresses()) {
            send(session.socket, payload, target)
        }
    }

    private fun send(socket: DatagramSocket, payload: ByteArray, target: InetAddress) {
        runCatching {
            socket.send(DatagramPacket(payload, payload.size, target, LanSyncConstants.UDP_DISCOVERY_PORT))
        }
    }

    companion object {
        private const val UDP_SOCKET_TIMEOUT_MS: Int = 1_500
        private const val ANNOUNCE_INTERVAL_MS: Long = 2_500L
    }
}
