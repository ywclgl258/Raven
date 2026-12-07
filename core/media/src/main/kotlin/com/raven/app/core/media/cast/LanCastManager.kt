package com.raven.app.core.media.cast

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.media.playback.tryMediaOperation
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Renderer transport snapshot; [durationMs] is `0` when the device does not report one. */
data class LanCastPosition(val positionMs: Long, val durationMs: Long)

/** Discovered DLNA/UPnP MediaRenderer on the user's private LAN. */
data class LanCastDevice(
    val id: String,
    val friendlyName: String,
    val controlUrl: String,
    val locationUrl: String,
    val host: String,
)

/**
 * Discovers private-LAN DLNA renderers, manages the relay and launches external players.
 * Renderer requests use raw HTTP because the app network configuration forbids cleartext OkHttp.
 */
class LanCastManager(
    private val context: Context?,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    private val lanUrlValidator: (String) -> Boolean = Companion::isAllowedLanUrl,
    private val downloadCaches: DownloadCaches? = null,
    private val transportFactory: MediaTransportDataSourceFactory? = null,
) {
    private val proxy by lazy { LanCastHttpProxy(dispatchers.io) }
    private val transport = LanCastControlTransport(dispatchers.io, lanUrlValidator)

    suspend fun discoverDevices(timeoutMs: Long = 2_000L): List<LanCastDevice> = withContext(dispatchers.io) {
        val ctx = currentCoroutineContext()
        val locations = try {
            LanCastDiscovery.findLocations(timeoutMs)
        } catch (error: Exception) {
            if (error !is CancellationException) RavenLog.w(LOG_TAG, "Could not discover LAN renderers", error)
            throw error
        }
        val devices = mutableListOf<LanCastDevice>()
        for (location in locations) {
            ctx.ensureActive()
            val xml = fetchXml(location) ?: continue
            parseDeviceDescriptionXml(xml, location)?.let(devices::add)
        }
        devices.distinctBy { it.controlUrl }
    }

    fun newCast(device: LanCastDevice, source: LanCastSource, title: String): Cast = Cast(device, source, title)

    /** Owns both pending setup and the relay once the renderer starts playing. */
    inner class Cast internal constructor(
        private val device: LanCastDevice,
        private val source: LanCastSource,
        private val title: String,
    ) : Closeable {
        private val lock = Any()
        private var relay: LanCastHttpProxy.Session? = null
        private var closed = false

        suspend fun play() {
            try {
                withContext(dispatchers.io) {
                    require(isAllowedLanUrl(device.controlUrl)) { "投屏目标地址不在局域网私有网段内" }
                    val host = URI(device.controlUrl).host
                    val renderer = InetAddress.getByAddress(host.split('.').map { it.toInt().toByte() }.toByteArray())
                        as Inet4Address
                    val session = startRelay(renderer)
                    postSoapAction(
                        controlUrl = device.controlUrl,
                        action = "SetAVTransportURI",
                        body = buildSetAvTransportUriSoap(session.url, title, session.mimeType, session.seekable),
                    )
                    postSoapAction(device.controlUrl, "Play", buildPlaySoap())
                }
            } catch (failure: Throwable) {
                close()
                if (failure !is CancellationException) RavenLog.w(LOG_TAG, "Could not start cast playback", failure)
                throw failure
            }
        }

        private fun startRelay(renderer: Inet4Address): LanCastHttpProxy.Session {
            val opener = LanCastMediaOpener.prepare(
                context ?: throw IOException("投屏中继不可用"),
                downloadCaches ?: throw IOException("投屏中继不可用"),
                transportFactory ?: throw IOException("投屏中继不可用"),
                source,
            )
            try {
                return synchronized(lock) {
                    if (closed) throw CancellationException("投屏会话已关闭")
                    check(relay == null)
                    proxy.start(opener, source.mimeType, renderer).also { relay = it }
                }
            } catch (failure: Throwable) {
                tryMediaOperation(LOG_TAG, "Could not close unstarted cast source", opener::close)
                throw failure
            }
        }

        suspend fun pause() = postAvTransport("Pause", buildPauseSoap())

        suspend fun resume() = postAvTransport("Play", buildPlaySoap())

        suspend fun seekTo(positionMs: Long) = postAvTransport("Seek", buildSeekSoap(positionMs))

        /** Reads the renderer's current position/duration; null when the device does not report it. */
        suspend fun position(): LanCastPosition? = withContext(dispatchers.io) {
            require(isAllowedLanUrl(device.controlUrl)) { "投屏目标地址不在局域网私有网段内" }
            val response = transport.request(
                method = "POST",
                rawUrl = device.controlUrl,
                headers = mapOf(
                    "SOAPACTION" to "\"$AV_TRANSPORT_SERVICE#GetPositionInfo\"",
                    "Content-Type" to "text/xml; charset=\"utf-8\"",
                ),
                body = buildGetPositionInfoSoap().toByteArray(Charsets.UTF_8),
            )
            if (response.statusCode !in 200..299) return@withContext null
            val xml = String(response.body, Charsets.UTF_8)
            val positionMs = LanCastSoap.parsePositionMs(xml) ?: return@withContext null
            LanCastPosition(positionMs, LanCastSoap.parseDurationMs(xml) ?: 0L)
        }

        suspend fun setVolume(percent: Int) = withContext(dispatchers.io) {
            require(isAllowedLanUrl(device.controlUrl)) { "投屏目标地址不在局域网私有网段内" }
            val response = transport.request(
                method = "POST",
                rawUrl = device.controlUrl,
                headers = mapOf(
                    "SOAPACTION" to "\"$RENDERING_CONTROL_SERVICE#SetVolume\"",
                    "Content-Type" to "text/xml; charset=\"utf-8\"",
                ),
                body = LanCastSoap.setVolume(percent).toByteArray(Charsets.UTF_8),
            )
            if (response.statusCode !in 200..299) throw IOException("DLNA SetVolume 失败 (HTTP ${response.statusCode})")
        }

        private suspend fun postAvTransport(action: String, body: String) {
            require(isAllowedLanUrl(device.controlUrl)) { "投屏目标地址不在局域网私有网段内" }
            postSoapAction(device.controlUrl, action, body)
        }

        suspend fun stop() {
            close()
            require(isAllowedLanUrl(device.controlUrl)) { "投屏目标地址不在局域网私有网段内" }
            postSoapAction(device.controlUrl, "Stop", buildStopSoap())
        }

        override fun close() {
            synchronized(lock) {
                closed = true
                relay?.close()
                relay = null
            }
        }
    }

    fun launchExternalPlayer(url: String, mimeType: String = "video/*"): Boolean {
        val appContext = context?.applicationContext ?: return false
        val intent = buildExternalPlayerIntent(url, mimeType) ?: return false
        return tryMediaOperation(LOG_TAG, "Could not launch external player") {
            try {
                appContext.startActivity(intent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        } == true
    }

    internal suspend fun fetchXml(locationUrl: String): String? {
        if (!lanUrlValidator(locationUrl)) return null
        return tryMediaOperation(LOG_TAG, "Could not fetch renderer description") {
            val response = try {
                transport.request(
                    method = "GET",
                    rawUrl = locationUrl,
                    headers = mapOf("Accept" to "text/xml, application/xml, */*"),
                )
            } catch (_: SocketTimeoutException) {
                return null
            }
            if (response.statusCode !in 200..299) return null
            String(response.body, Charsets.UTF_8)
        }
    }

    internal suspend fun postSoapAction(controlUrl: String, action: String, body: String) {
        if (!lanUrlValidator(controlUrl)) throw IOException("拒绝向非局域网地址发送投屏指令")
        val response = transport.request(
            method = "POST",
            rawUrl = controlUrl,
            headers = mapOf(
                "SOAPACTION" to "\"$AV_TRANSPORT_SERVICE#$action\"",
                "Content-Type" to "text/xml; charset=\"utf-8\"",
            ),
            body = body.toByteArray(Charsets.UTF_8),
        )
        if (response.statusCode !in 200..299) {
            throw IOException("DLNA $action 失败 (HTTP ${response.statusCode})")
        }
    }

    companion object {
        const val SSDP_MULTICAST_ADDR: String = "239.255.255.250"
        const val SSDP_PORT: Int = 1900
        const val AV_TRANSPORT_SERVICE: String = "urn:schemas-upnp-org:service:AVTransport:1"
        const val RENDERING_CONTROL_SERVICE: String = "urn:schemas-upnp-org:service:RenderingControl:1"
        internal const val MAX_DESCRIPTION_XML_BYTES: Int = LanCastControlTransport.MAX_DESCRIPTION_XML_BYTES
        private const val LOG_TAG = "LanCast"

        fun buildSsdpSearchPayload(): String = LanCastDiscovery.buildSearchPayload()

        fun parseSsdpLocation(rawResponse: String): String? = LanCastDiscovery.parseLocation(rawResponse)

        fun isRfc1918Ipv4(host: String): Boolean = LanCastDiscovery.isRfc1918Ipv4(host)

        fun isAllowedLanUrl(rawUrl: String): Boolean = LanCastDiscovery.isAllowedLanUrl(rawUrl)

        fun parseDeviceDescriptionXml(xml: String, locationUrl: String): LanCastDevice? =
            LanCastDiscovery.parseDescription(xml, locationUrl)

        fun buildSetAvTransportUriSoap(
            streamUrl: String,
            title: String,
            mimeType: String = "video/mp4",
            seekable: Boolean = true,
        ): String = LanCastSoap.setTransportUri(streamUrl, title, mimeType, seekable)

        fun buildPlaySoap(): String = LanCastSoap.play()

        fun buildStopSoap(): String = LanCastSoap.stop()

        fun buildPauseSoap(): String = LanCastSoap.pause()

        fun buildSeekSoap(positionMs: Long): String = LanCastSoap.seek(positionMs)

        fun buildGetPositionInfoSoap(): String = LanCastSoap.getPositionInfo()

        fun buildExternalPlayerIntent(url: String, mimeType: String = "video/*"): Intent? {
            val trimmed = url.trim()
            if (trimmed.isEmpty()) return null
            val parsed = trimmed.toUri()
            val scheme = parsed.scheme?.lowercase(Locale.ROOT)
            if (scheme !in setOf("http", "https", "file", "content")) return null
            return Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(parsed, mimeType)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}
