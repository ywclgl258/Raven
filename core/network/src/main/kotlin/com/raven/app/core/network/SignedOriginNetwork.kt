package com.raven.app.core.network

import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.requireSignedUrl
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.OkHttpClient

/** Isolated transport for opt-in signed origins. All hops require another explicit request. */
internal fun signedOriginClient(base: OkHttpClient, registry: () -> SiteRegistry): OkHttpClient =
    base.newBuilder()
        .proxy(Proxy.NO_PROXY)
        .dns(Dns { host -> base.dns.lookup(host).filter(::isPublicAddress).ifEmpty { throw UnknownHostException(host) } })
        .cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .addInterceptor { chain ->
            val request = chain.request()
            val tag = request.tag(SiteRequestTag::class.java)
            val id = tag?.siteId ?: throw IOException("Missing signed site identity")
            val catalog = registry().catalog.value
            val descriptor = catalog.identities[id] ?: throw IOException("Unknown signed site identity")
            val siteRequest = tag.siteRequest
            val media = siteRequest == null || siteRequest.kind in setOf(SiteRequestKind.MEDIA, SiteRequestKind.IMAGE)
            if (id !in catalog.signedOrigins || registry().get(id) == null ||
                request.method !in setOf("GET", "HEAD")
            ) throw IOException("Invalid signed site request")
            try {
                descriptor.requireSignedUrl(request.url.toString(), media)
                listOfNotNull(request.header("Referer"), request.header("Origin"))
                    .forEach { descriptor.requireSignedUrl(it) }
            } catch (invalid: IllegalArgumentException) {
                throw IOException("Origin is not declared by the signed plugin", invalid)
            }
            val builder = request.newBuilder()
            request.headers.names().filterNot { it.lowercase() in signedHeaders }.forEach(builder::removeHeader)
            chain.proceed(builder.build())
        }
        .build()

private val signedHeaders = setOf("accept", "accept-language", "user-agent", "referer", "origin", "range")

internal fun isPublicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress
    ) return false
    val bytes = address.address.map { it.toInt() and 0xff }
    val (first, second) = bytes
    if (bytes.size == 4) {
        val third = bytes[2]
        return first in 1..223 && !(first == 100 && second in 64..127) &&
            !(first == 192 && second == 0 && third in setOf(0, 2)) &&
            !(first == 192 && second == 88 && third == 99) &&
            !(first == 198 && (second in 18..19 || second == 51 && third == 100)) &&
            !(first == 203 && second == 0 && third == 113)
    }
    return first in 0x20..0x3f && !(first == 0x20 && second == 0x02) &&
        !(first == 0x20 && second == 0x01 && (bytes[2] <= 1 || bytes[2] == 0x0d && bytes[3] == 0xb8))
}

/** Sends requests outside every signed origin to [legacy]; matching ones get a site tag and [isolated]. */
private fun routeSignedOriginRequest(
    legacy: Call.Factory,
    isolated: Call.Factory,
    registry: () -> SiteRegistry,
    request: okhttp3.Request,
): Pair<Call.Factory, okhttp3.Request> {
    val catalog = registry().catalog.value
    val tag = request.tag(SiteRequestTag::class.java)
    val id = tag?.siteId ?: catalog.signedOrigins.singleOrNull {
        catalog.identities[it]?.let { site ->
            request.url.host in (site.allHosts + site.networkProfile.apiHosts + site.networkProfile.mediaDomains)
        } == true
    }
    if (id == null || id !in catalog.signedOrigins) return legacy to request
    return isolated to request.newBuilder()
        .tag(SiteRequestTag::class.java, tag ?: SiteRequestTag(siteId = id))
        .build()
}

internal class SignedOriginCalls(
    legacy: Call.Factory,
    isolated: Call.Factory,
    registry: () -> SiteRegistry,
) : Call.Factory by dispatchCallFactory({ request ->
    routeSignedOriginRequest(legacy, isolated, registry, request)
})