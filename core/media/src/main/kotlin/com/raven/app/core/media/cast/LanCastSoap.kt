package com.raven.app.core.media.cast

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.cast.LanCastManager.Companion.AV_TRANSPORT_SERVICE
import com.raven.app.core.media.cast.LanCastManager.Companion.RENDERING_CONTROL_SERVICE

internal object LanCastSoap {
    fun setTransportUri(
        streamUrl: String,
        title: String,
        mimeType: String = "video/mp4",
        seekable: Boolean = true,
    ): String = castXml(0) {
        text(AV_TRANSPORT_SERVICE)
        text(streamUrl)
        text(title)
        text(mimeType)
        text(lanCastDlnaFeatures(seekable))
    }

    fun play(): String = envelope("Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")

    fun pause(): String = envelope("Pause", "<InstanceID>0</InstanceID>")

    fun stop(): String = envelope("Stop", "<InstanceID>0</InstanceID>")

    fun seek(positionMs: Long): String = castXml(2) {
        text(AV_TRANSPORT_SERVICE)
        long(positionMs)
    }

    fun getPositionInfo(): String = envelope("GetPositionInfo", "<InstanceID>0</InstanceID>")

    fun setVolume(percent: Int): String = castXml(3) {
        text(RENDERING_CONTROL_SERVICE)
        int(percent)
    }

    /** Parses `RelTime` (`HH:MM:SS`) from a GetPositionInfo response; null when absent. */
    fun parsePositionMs(xml: String): Long? = parseDlnaTime(xml, 4)

    fun parseDurationMs(xml: String): Long? = parseDlnaTime(xml, 5)

    private fun envelope(action: String, body: String): String = castXml(1) {
        text(AV_TRANSPORT_SERVICE)
        text(action)
        text(body)
    }

    private fun parseDlnaTime(xml: String, mode: Int): Long? {
        val (present, ms) = checkNotNull(RustParsers.request(742, {
            int(mode)
            text(xml)
        }) {
            flag() to long()
        }) { "Rust op 742 unavailable" }
        return if (present) ms else null
    }

    private fun castXml(mode: Int, write: RustParsers.Packet.() -> Unit): String =
        checkNotNull(RustParsers.request(742, {
            int(mode)
            write()
        }) { text() }) { "Rust op 742 unavailable" }
}
