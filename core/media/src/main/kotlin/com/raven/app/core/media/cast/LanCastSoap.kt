package com.raven.app.core.media.cast

import com.raven.app.core.media.cast.LanCastManager.Companion.AV_TRANSPORT_SERVICE
import com.raven.app.core.media.cast.LanCastManager.Companion.RENDERING_CONTROL_SERVICE

internal object LanCastSoap {
    fun setTransportUri(
        streamUrl: String,
        title: String,
        mimeType: String = "video/mp4",
        seekable: Boolean = true,
    ): String {
        val safeUrl = escapeXml(streamUrl)
        val safeTitle = escapeXml(title.ifBlank { "Raven Video" })
        val protocol = escapeXml("http-get:*:$mimeType:${lanCastDlnaFeatures(seekable)}")
        val metadata =
            """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" """ +
                """xmlns:dc="http://purl.org/dc/elements/1.1/" """ +
                """xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">""" +
                """<item id="0" parentID="-1" restricted="1">""" +
                """<dc:title>$safeTitle</dc:title>""" +
                """<upnp:class>object.item.videoItem</upnp:class>""" +
                """<res protocolInfo="$protocol">$safeUrl</res>""" +
                """</item></DIDL-Lite>"""
        return buildString {
            append("""<?xml version="1.0" encoding="utf-8"?>""")
            append("""<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">""")
            append("""<s:Body><u:SetAVTransportURI xmlns:u="$AV_TRANSPORT_SERVICE">""")
            append("<InstanceID>0</InstanceID><CurrentURI>$safeUrl</CurrentURI>")
            append("<CurrentURIMetaData>${escapeXml(metadata)}</CurrentURIMetaData>")
            append("</u:SetAVTransportURI></s:Body></s:Envelope>")
        }
    }

    fun play(): String = envelope("Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")

    fun pause(): String = envelope("Pause", "<InstanceID>0</InstanceID>")

    fun stop(): String = envelope("Stop", "<InstanceID>0</InstanceID>")

    fun seek(positionMs: Long): String = envelope(
        "Seek",
        "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatDlnaTime(positionMs)}</Target>",
    )

    fun getPositionInfo(): String = envelope("GetPositionInfo", "<InstanceID>0</InstanceID>")

    fun setVolume(percent: Int): String = buildString {
        append("""<?xml version="1.0" encoding="utf-8"?>""")
        append("""<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">""")
        append("""<s:Body><u:SetVolume xmlns:u="$RENDERING_CONTROL_SERVICE">""")
        append("<InstanceID>0</InstanceID><Channel>Master</Channel>")
        append("<DesiredVolume>${percent.coerceIn(0, 100)}</DesiredVolume>")
        append("</u:SetVolume></s:Body></s:Envelope>")
    }

    /** Parses `RelTime` (`HH:MM:SS`) from a GetPositionInfo response; null when absent. */
    fun parsePositionMs(xml: String): Long? = parseDlnaTime(positionTag.find(xml)?.groupValues?.getOrNull(1))

    fun parseDurationMs(xml: String): Long? = parseDlnaTime(durationTag.find(xml)?.groupValues?.getOrNull(1))

    private fun envelope(action: String, body: String): String = buildString {
        append("""<?xml version="1.0" encoding="utf-8"?>""")
        append("""<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">""")
        append("""<s:Body><u:$action xmlns:u="$AV_TRANSPORT_SERVICE">""")
        append(body)
        append("</u:$action></s:Body></s:Envelope>")
    }

    private fun formatDlnaTime(positionMs: Long): String {
        val total = positionMs.coerceAtLeast(0L) / 1_000L
        return "%02d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
    }

    private fun parseDlnaTime(raw: String?): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = text.split(':')
        if (parts.size != 3) return null
        val h = parts[0].toLongOrNull() ?: return null
        val m = parts[1].toLongOrNull() ?: return null
        val sec = parts[2].substringBefore('.').toLongOrNull() ?: return null
        return ((h * 3600) + (m * 60) + sec) * 1_000L
    }

    private val positionTag = Regex("(?is)<RelTime>\\s*([^<]+?)\\s*</RelTime>")
    private val durationTag = Regex("(?is)<TrackDuration>\\s*([^<]+?)\\s*</TrackDuration>")

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
