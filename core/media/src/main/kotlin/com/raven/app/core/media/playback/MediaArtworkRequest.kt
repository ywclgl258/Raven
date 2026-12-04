package com.raven.app.core.media.playback

import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.network.SiteRequestTag
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import okhttp3.Request

/**
 * Validated artwork URI routing decision for Media3 system notification & lockscreen artwork loading.
 */
internal sealed interface ArtworkUriTarget {
    data class Remote(val url: String, val host: String) : ArtworkUriTarget
    data class LocalFile(val path: String) : ArtworkUriTarget
    data class Rejected(val reason: String) : ArtworkUriTarget
}

internal fun isSupportedMediaArtworkMimeType(mimeType: String): Boolean {
    val normalized = mimeType.trim().substringBefore(';').trim().lowercase(Locale.ROOT)
    return normalized in SUPPORTED_ARTWORK_MIME_TYPES
}

internal fun resolveArtworkUriTarget(
    rawUri: String,
    fallbackFilePath: String? = null,
): ArtworkUriTarget {
    val trimmed = rawUri.trim()
    if (trimmed.isEmpty()) return ArtworkUriTarget.Rejected("Blank artwork URI")
    val parsed = try {
        URI(trimmed)
    } catch (_: URISyntaxException) {
        return ArtworkUriTarget.Rejected("Malformed artwork URI")
    }
    val scheme = parsed.scheme?.lowercase(Locale.ROOT)
        ?: return ArtworkUriTarget.Rejected("Missing artwork URI scheme")
    return when (scheme) {
        "http", "https" -> {
            if (!parsed.rawUserInfo.isNullOrEmpty()) {
                return ArtworkUriTarget.Rejected("Artwork URI must not embed credentials")
            }
            val host = parsed.host?.trim().orEmpty()
            if (host.isEmpty()) {
                ArtworkUriTarget.Rejected("Remote artwork URI missing host")
            } else {
                ArtworkUriTarget.Remote(url = trimmed, host = host)
            }
        }
        "file" -> {
            if (!parsed.host.isNullOrBlank()) {
                return ArtworkUriTarget.Rejected("Remote file URI authority is not allowed")
            }
            val path = parsed.path?.takeIf { it.isNotBlank() }
                ?: fallbackFilePath?.takeIf { it.isNotBlank() }
                ?: return ArtworkUriTarget.Rejected("Local file artwork URI missing path")
            ArtworkUriTarget.LocalFile(path = path)
        }
        else -> ArtworkUriTarget.Rejected("Unsupported artwork URI scheme: $scheme")
    }
}

/**
 * Credential and identity headers that must NEVER be manually attached onto artwork requests.
 */
internal fun isRestrictedArtworkHeader(name: String): Boolean {
    val lower = name.trim().lowercase(Locale.ROOT)
    return lower in RESTRICTED_ARTWORK_HEADERS
}

/**
 * Builds an artwork HTTP request with site-scoped `Referer`, `User-Agent`, and non-credential
 * extra media headers ONLY when [host] belongs to a registered [SitePlugin]. Never leaks cookies,
 * authorization headers, or another site's `Referer` to unmatched domains.
 */
internal fun buildArtworkHttpRequest(
    url: String,
    host: String,
    siteRegistry: SiteRegistry?,
): Request {
    val plugin: SitePlugin? = if (host.isNotBlank()) siteRegistry?.findForMediaHost(host) else null
    val descriptor = plugin?.descriptor
    val builder = Request.Builder()
        .url(url)
        .get()
        .header("Accept", RavenMediaBitmapLoader.ARTWORK_ACCEPT_HEADER)

    val userAgent = descriptor?.networkProfile?.userAgent?.takeIf { it.isNotBlank() }
        ?: SiteNetworkProfile.DEFAULT_MOBILE_UA
    builder.header("User-Agent", userAgent)

    if (plugin != null && descriptor != null) {
        builder.tag(
            SiteRequestTag::class.java,
            SiteRequestTag(
                siteId = plugin.id,
                siteRequest = SiteHttpRequest(
                    url = url,
                    siteId = plugin.id,
                    kind = SiteRequestKind.IMAGE,
                ),
            ),
        )
        val referer = descriptor.networkProfile.mediaReferer.ifBlank { descriptor.networkProfile.referer }
            .ifBlank { descriptor.baseUrl.takeIf { it.isNotBlank() }?.let { "$it/" }.orEmpty() }
        if (referer.isNotBlank()) {
            builder.header("Referer", referer)
        }
        val extraHeaders = plugin.mediaTransportHook.extraMediaHeaders(url)
        for ((name, value) in extraHeaders) {
            if (name.isBlank() || value.isBlank() || isRestrictedArtworkHeader(name)) continue
            builder.header(name, value)
        }
    }

    return builder.build()
}

private val SUPPORTED_ARTWORK_MIME_TYPES: Set<String> = setOf(
    "image/jpeg",
    "image/jpg",
    "image/png",
    "image/webp",
    "image/gif",
    "image/bmp",
    "image/x-ms-bmp",
    "image/heif",
    "image/heic",
    "image/avif",
)

private val RESTRICTED_ARTWORK_HEADERS: Set<String> = setOf(
    "authorization",
    "cookie",
    "proxy-authorization",
    "x-auth-token",
    "x-api-key",
    "x-access-token",
    "x-csrf-token",
)
