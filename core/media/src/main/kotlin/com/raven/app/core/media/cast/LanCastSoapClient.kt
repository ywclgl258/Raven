package com.raven.app.core.media.cast

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.playback.tryMediaOperation
import java.io.IOException
import java.net.SocketTimeoutException

/** Raw LAN SOAP transport for DLNA renderers, kept out of [LanCastManager] for file-size budget. */
internal class LanCastSoapClient(
    private val transport: LanCastControlTransport,
    private val lanUrlValidator: (String) -> Boolean,
) {
    suspend fun fetchXml(locationUrl: String): String? {
        if (!lanUrlValidator(locationUrl)) return null
        return tryMediaOperation(LOG_TAG, "Could not fetch renderer description") {
            val response = try {
                transport.request(
                    method = "GET",
                    rawUrl = locationUrl,
                    headers = mapOf("Accept" to "text/xml, application/xml, */*"),
                )
            } catch (timeout: SocketTimeoutException) {
                RavenLog.w(LOG_TAG, "Timed out fetching renderer description", timeout)
                return null
            }
            if (response.statusCode !in 200..299) return null
            String(response.body, Charsets.UTF_8)
        }
    }

    suspend fun postSoapAction(controlUrl: String, action: String, body: String) {
        if (!lanUrlValidator(controlUrl)) throw IOException("拒绝向非局域网地址发送投屏指令")
        val response = transport.request(
            method = "POST",
            rawUrl = controlUrl,
            headers = mapOf(
                "SOAPACTION" to "\"${LanCastManager.AV_TRANSPORT_SERVICE}#$action\"",
                "Content-Type" to "text/xml; charset=\"utf-8\"",
            ),
            body = body.toByteArray(Charsets.UTF_8),
        )
        if (response.statusCode !in 200..299) {
            throw IOException("DLNA $action 失败 (HTTP ${response.statusCode})")
        }
    }

    private companion object {
        const val LOG_TAG = "LanCast"
    }
}
