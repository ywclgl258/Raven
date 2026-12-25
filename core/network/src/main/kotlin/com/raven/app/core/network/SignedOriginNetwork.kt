package com.raven.app.core.network

import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.requireSignedUrl
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.Request

/** Isolated Rust transport configuration for opt-in signed origins. All hops require another explicit request. */
internal fun signedOriginClient(base: RavenHttpClient, registry: () -> SiteRegistry): RavenHttpClient =
    base.copy(
        proxy = Proxy.NO_PROXY,
        dns = Dns { host -> base.dns.lookup(host).filter(::isPublicAddress).ifEmpty { throw UnknownHostException(host) } },
        cookieJar = CookieJar.NO_COOKIES,
        cache = null,
        followRedirects = false,
        followSslRedirects = false,
        retryOnConnectionFailure = false,
        isolated = true,
        signedOriginGuard = true,
        siteRegistryProvider = registry,
    )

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

internal fun routeSignedOriginRequest(
    legacy: RavenHttpClient,
    isolated: RavenHttpClient,
    registry: () -> SiteRegistry,
    request: Request,
): Pair<RavenHttpClient, Request> {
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
