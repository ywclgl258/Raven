package com.raven.app.core.media.cast

import com.raven.app.core.media.cast.LanCastManager.Companion.AV_TRANSPORT_SERVICE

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

    fun play(): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
          <s:Body>
            <u:Play xmlns:u="$AV_TRANSPORT_SERVICE">
              <InstanceID>0</InstanceID>
              <Speed>1</Speed>
            </u:Play>
          </s:Body>
        </s:Envelope>
    """.trimIndent()

    fun stop(): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
          <s:Body>
            <u:Stop xmlns:u="$AV_TRANSPORT_SERVICE">
              <InstanceID>0</InstanceID>
            </u:Stop>
          </s:Body>
        </s:Envelope>
    """.trimIndent()

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
