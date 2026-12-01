package com.raven.app.core.media.playback

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StreamSubtitle
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import kotlinx.coroutines.withContext

class AudioSubtitleLoader(
    private val client: HttpClientAdapter,
    private val dispatchers: AppDispatchers,
) {
    suspend fun load(siteId: SiteId, subtitle: StreamSubtitle): String = withContext(dispatchers.io) {
        if (!UrlSanitizer.isHttpsUrl(subtitle.url)) throw IOException("字幕地址无效")
        val response = client.execute(
            SiteHttpRequest(
                url = subtitle.url,
                siteId = siteId,
                kind = SiteRequestKind.MEDIA,
                sessionScope = RequestSessionScope.ISOLATED,
                allowCookies = false,
                allowCache = false,
                // Ask range-capable CDNs for one extra byte to distinguish oversized files.
                rangeHeader = "bytes=0-$MAX_SUBTITLE_BYTES",
            ),
        )
        if (!response.isSuccessful) throw IOException("字幕请求失败（HTTP ${response.code}）")
        val bytes = response.body
        if (bytes.size > MAX_SUBTITLE_BYTES) throw IOException("字幕文件过大")
        if (response.code == 206 && response.contentRange != "bytes 0-${bytes.lastIndex}/${bytes.size}") {
            throw IOException("字幕文件不完整")
        }
        val charset = when {
            bytes.size < 2 -> Charsets.UTF_8
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE
            bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        String(bytes, charset).removePrefix("\uFEFF")
    }
}
