package com.raven.app.core.network

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import okhttp3.Call
import okhttp3.Request

/**
 * Lightweight [Call.Factory] adapter that bridges the internal [SiteImageHeadersInterceptor.INTERNAL_SITE_ID_HEADER]
 * from Coil 3's `OkHttpNetworkFetcherFactory` into an OkHttp [SiteRequestTag] and opts anonymous
 * live cover requests into the Rust streaming transport, stripping the synthetic header before the
 * request enters OkHttp interceptors or leaves the device.
 */
internal class SiteTagBridgingCallFactory(
    delegate: Call.Factory,
) : Call.Factory by taggedMediaCallFactory(delegate, ::bridgeSiteTag)

private const val MAX_COVER_BYTES: Int = 32 * 1024 * 1024

private fun bridgeSiteTag(request: Request): Request {
    val rawSiteId = request.header(SiteImageHeadersInterceptor.INTERNAL_SITE_ID_HEADER)
    if (rawSiteId.isNullOrBlank()) {
        return request
    }
    val siteId = runCatching { SiteId.of(rawSiteId) }.getOrNull()
    return request.newBuilder()
        .removeHeader(SiteImageHeadersInterceptor.INTERNAL_SITE_ID_HEADER)
        .apply {
            if (siteId != null && request.tag(SiteRequestTag::class.java) == null) {
                tag(
                    SiteRequestTag::class.java,
                    SiteRequestTag(
                        siteId = siteId,
                        siteRequest = SiteHttpRequest(
                            url = request.url.toString(),
                            siteId = siteId,
                            kind = SiteRequestKind.IMAGE,
                            allowCookies = false,
                            allowCache = false,
                        ),
                    ),
                )
            }
            if (siteId != null && siteId.isLive && request.tag(NativePublicRead::class.java) == null) {
                tag(NativePublicRead::class.java, NativePublicRead(MAX_COVER_BYTES))
            }
        }
        .build()
}
