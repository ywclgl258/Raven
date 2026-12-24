@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.playback

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.network.NativePublicRead
import com.raven.app.core.network.SiteRequestTag
import com.raven.app.core.network.taggedMediaCallFactory
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.OkHttpClient

/**
 * Bridges [SitePlugin.mediaTransportHook] and the shared `MEDIA` [OkHttpClient] into Media3 [DataSource.Factory].
 *
 * - Resolves owning [SitePlugin] per request without hardcoded `when (siteId)` branches.
 * - Attaches [SiteRequestTag] so `:core:network`'s header interceptor and redirect cache apply cleanly.
 * - Attaches non-credential extra headers from [MediaTransportHook.extraMediaHeaders] and stream headers.
 * - Delegates candidate wrapped responses to [UnwrappingMediaDataSource], which can still stream plain responses.
 */
class MediaTransportDataSourceFactory(
    private val mediaClient: OkHttpClient,
    private val originCalls: (Call.Factory) -> Call.Factory = { it },
    private val siteRegistryProvider: () -> SiteRegistry,
) {
    fun resolvePlugin(siteId: SiteId?, url: String, cacheKey: String? = null): SitePlugin? {
        val registry = siteRegistryProvider()
        siteId?.let { registry.record(it) }?.let { return it }
        cacheKey?.substringBefore(':')?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { registry.record(SiteId.of(raw)) }.getOrNull()?.let { return it }
        }
        val host = runCatching {
            // JVM tests need java.net.URI because the Android host parser is stubbed.
            java.net.URI(url).host?.takeIf { it.isNotBlank() }
                ?: url.toUri().host?.takeIf { it.isNotBlank() }
        }.getOrNull().orEmpty()
        return if (host.isNotBlank()) registry.findForMediaHost(host) else null
    }

    internal fun usesSignedOrigins(siteId: SiteId?): Boolean =
        siteId != null && siteId in siteRegistryProvider().catalog.value.signedOrigins

    fun resolveTransportHook(siteId: SiteId?, url: String): MediaTransportHook =
        resolvePlugin(siteId, url)?.mediaTransportHook ?: MediaTransportHook.None

    fun resolveMimeTypeHint(siteId: SiteId?, url: String, explicitMimeHint: String? = null): String? {
        if (!explicitMimeHint.isNullOrBlank()) return explicitMimeHint
        val hook = resolveTransportHook(siteId, url)
        return HlsDownloadSupport.mimeTypeHint(url, hook)
    }

    fun createFactory(
        siteId: SiteId? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): DataSource.Factory = DataSource.Factory {
        RoutedMediaDataSource(
            mediaClient = originCalls(mediaClient),
            siteId = siteId,
            extraHeaders = extraHeaders,
            pluginResolver = ::resolvePlugin,
            signedOriginCheck = ::usesSignedOrigins,
        )
    }

    /** Keeps the playback transport and unwrap hook while isolating cast requests from site sessions. */
    internal fun createLanCastDataSource(
        siteId: SiteId?,
        extraHeaders: Map<String, String>,
        onCall: (Call) -> Unit,
    ): DataSource.Factory = DataSource.Factory {
        RoutedMediaDataSource(
            mediaClient = originCalls(lanCastClient),
            siteId = siteId,
            extraHeaders = extraHeaders,
            pluginResolver = ::resolvePlugin,
            signedOriginCheck = ::usesSignedOrigins,
            onCastCall = onCall,
        )
    }

    internal val lanCastClient: OkHttpClient by lazy {
        // Derive from the injected shared mediaClient so we reuse the single global ConnectionPool
        // and Dispatcher while stripping site-session interceptors, cookies, proxies, and credentials.
        // HLS manifests and CDN redirects can select additional origins; resolve only public
        // addresses at connection time so a name cannot change from a public host to a LAN host.
        mediaClient.newBuilder()
            .apply {
                interceptors().clear()
                networkInterceptors().clear()
            }
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    mediaClient.dns.lookup(hostname).filter(::isPublicCastAddress).ifEmpty {
                        throw UnknownHostException("No public media address")
                    }
            })
            .cache(null)
            .proxy(Proxy.NO_PROXY)
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE)
            .followSslRedirects(false)
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                if (request.url.username.isNotEmpty() || request.url.password.isNotEmpty() ||
                    !isPublicCastAddress(chain.connection()?.route()?.socketAddress?.address)
                ) {
                    throw IOException("Invalid cast media origin")
                }
                chain.proceed(
                    request.newBuilder()
                        .removeHeader("Cookie")
                        .removeHeader("Authorization")
                        .removeHeader("Proxy-Authorization")
                        .build(),
                )
            }
            .build()
    }

    private fun isPublicCastAddress(address: InetAddress?): Boolean {
        if (address == null || address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress
        ) return false
        val bytes = address.address
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        return if (address is Inet4Address) {
            first in 1..223 && (first != 100 || second !in 64..127) && (first != 198 || second !in 18..19)
        } else {
            first in 0x20..0x3f && (first != 0x20 || second != 0x02)
        }
    }

    private class RoutedMediaDataSource(
        private val mediaClient: Call.Factory,
        private val siteId: SiteId?,
        private val extraHeaders: Map<String, String>,
        private val pluginResolver: (SiteId?, String, String?) -> SitePlugin?,
        private val signedOriginCheck: (SiteId?) -> Boolean,
        private val onCastCall: ((Call) -> Unit)? = null,
    ) : DataSource {
        private var delegate: DataSource? = null
        private val listeners = mutableListOf<TransferListener>()

        override fun addTransferListener(transferListener: TransferListener) {
            listeners += transferListener
            delegate?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val url = dataSpec.uri.toString()
            val plugin = pluginResolver(siteId, url, dataSpec.key)
            val resolvedSiteId = siteId ?: plugin?.id
            val hook = plugin?.mediaTransportHook ?: MediaTransportHook.None
            val descriptor = plugin?.descriptor

            val callFactory = taggedMediaCallFactory(
                delegate = mediaClient,
                tagRequest = { request ->
                    tagMediaRequest(
                        request = request,
                        resolvedSiteId = resolvedSiteId,
                        isCast = onCastCall != null,
                        signedOriginCheck = signedOriginCheck,
                    )
                },
                onCall = onCastCall,
            )

            val mergedHeaders = LinkedHashMap<String, String>()
            val referer = descriptor?.networkProfile?.mediaReferer?.takeIf { it.isNotBlank() }
                ?: descriptor?.networkProfile?.referer?.takeIf { it.isNotBlank() }
                ?: descriptor?.baseUrl?.takeIf { it.isNotBlank() }?.let { "$it/" }
                ?: dataSpec.uri.host?.takeIf { it.isNotBlank() }?.let { "https://$it/" }
            if (!referer.isNullOrBlank()) {
                mergedHeaders["Referer"] = referer
            }
            for ((name, value) in hook.extraMediaHeaders(url)) {
                if (allowedHeader(name)) mergedHeaders[name] = value
            }
            for ((name, value) in extraHeaders) {
                if (allowedHeader(name)) mergedHeaders[name] = value
            }

            val profileUa = descriptor?.networkProfile?.userAgent?.takeIf { it.isNotBlank() }
                ?: SiteNetworkProfile.DEFAULT_MOBILE_UA
            val ua = if (onCastCall == null) profileUa else {
                mergedHeaders.entries.lastOrNull { it.key.equals("User-Agent", true) }?.value ?: profileUa
            }

            val okHttpSource: DataSource = OkHttpDataSource.Factory(callFactory)
                .setUserAgent(ua)
                .setDefaultRequestProperties(mergedHeaders)
                .createDataSource()

            val wrapped: DataSource = if (hook.requiresFullResponseUnwrap(url)) {
                UnwrappingMediaDataSource(okHttpSource, hook)
            } else {
                okHttpSource
            }
            delegate = wrapped
            listeners.forEach(wrapped::addTransferListener)
            return wrapped.open(dataSpec)
        }

        private fun allowedHeader(name: String): Boolean = if (onCastCall == null) {
            !isCredentialHeader(name)
        } else {
            name.equals("Referer", true) || name.equals("User-Agent", true) || name.equals("Origin", true)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

        override fun getUri(): Uri? = delegate?.uri

        override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders.orEmpty()

        override fun close() {
            try {
                delegate?.close()
            } finally {
                delegate = null
            }
        }
    }

    companion object {
        internal fun isCredentialHeader(name: String): Boolean =
            name.equals("Authorization", ignoreCase = true) || name.equals("Cookie", ignoreCase = true)

        internal fun tagMediaRequest(
            request: okhttp3.Request,
            resolvedSiteId: SiteId?,
            isCast: Boolean,
            signedOriginCheck: (SiteId?) -> Boolean,
        ): okhttp3.Request = request.newBuilder()
            .tag(
                SiteRequestTag::class.java,
                SiteRequestTag(
                    siteId = resolvedSiteId,
                    siteRequest = SiteHttpRequest(
                        url = request.url.toString(),
                        siteId = resolvedSiteId,
                        kind = SiteRequestKind.MEDIA,
                        sessionScope = if (isCast) RequestSessionScope.ISOLATED else RequestSessionScope.SITE,
                    ),
                ),
            )
            .apply {
                if (!isCast &&
                    resolvedSiteId != null &&
                    resolvedSiteId.isLive &&
                    !signedOriginCheck(resolvedSiteId)
                ) {
                    tag(NativePublicRead::class.java, NativePublicRead(0))
                }
            }
            .build()
    }
}
