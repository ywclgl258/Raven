package com.raven.app.core.network

import coil3.Extras
import coil3.Uri
import coil3.getExtra
import coil3.key.Keyer
import coil3.request.ImageRequest
import coil3.request.Options
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry

/**
 * Coil 3 request extras for site-partitioned cover & artwork loading.
 */
object RavenImageExtras {
    /** Explicit owning [SiteId] attached to Coil [ImageRequest]s for header & cache isolation. */
    val SiteIdKey: Extras.Key<SiteId?> = Extras.Key(default = null)

    /**
     * Computes the deterministic site-partitioned cache key `"<siteId>|<url>"` used by both
     * memory keyers and disk cache keys.
     */
    fun partitionCacheKey(
        url: String,
        explicitSiteId: SiteId?,
        siteRegistry: SiteRegistry,
    ): String {
        val resolvedSiteId = explicitSiteId
            ?: UrlSanitizer.extractHost(url)?.let { host -> siteRegistry.findForMediaHost(host)?.id }
        val partition = resolvedSiteId?.value ?: SitePartitionedUriKeyer.GLOBAL_PARTITION
        return "$partition|$url"
    }
}

/**
 * Attaches [siteId] to a Coil 3 [ImageRequest.Builder] so [RavenImageLoaderFactory]'s single
 * [ImageLoader] applies per-site headers and site-partitioned memory/disk cache keys.
 */
fun ImageRequest.Builder.ravenSiteId(siteId: SiteId?): ImageRequest.Builder = apply {
    extras.set(RavenImageExtras.SiteIdKey, siteId)
}

/**
 * Decorator matching `:core:designsystem`'s `LocalRavenImageRequestDecorator` signature.
 */
fun ravenImageRequestDecorator(
    builder: ImageRequest.Builder,
    siteId: SiteId?,
): ImageRequest.Builder = builder.ravenSiteId(siteId)

/**
 * Partitions Coil 3 memory cache keys for [Uri] data strictly by owning [SiteId]
 * (`"<siteId>|<uri>"`) so covers from different sites (e.g. E-Hentai vs ExHentai sharing
 * `ehgt.org`) never collide or poison each other.
 */
class SitePartitionedUriKeyer(
    private val siteRegistryProvider: () -> SiteRegistry,
) : Keyer<Uri> {
    override fun key(data: Uri, options: Options): String {
        val rawUrl = data.toString()
        val siteId = options.getExtra(RavenImageExtras.SiteIdKey)
            ?: data.authority?.substringBefore(':')?.let { host ->
                siteRegistryProvider().findForMediaHost(host)?.id
            }
        val partition = siteId?.value ?: GLOBAL_PARTITION
        return "$partition|$rawUrl"
    }

    companion object {
        const val GLOBAL_PARTITION: String = "global"
    }
}

/**
 * Partitions Coil 3 memory cache keys for raw [String] URLs strictly by owning [SiteId].
 */
class SitePartitionedStringKeyer(
    private val siteRegistryProvider: () -> SiteRegistry,
) : Keyer<String> {
    override fun key(data: String, options: Options): String {
        val siteId = options.getExtra(RavenImageExtras.SiteIdKey)
            ?: UrlSanitizer.extractHost(data)?.let { host ->
                siteRegistryProvider().findForMediaHost(host)?.id
            }
        val partition = siteId?.value ?: SitePartitionedUriKeyer.GLOBAL_PARTITION
        return "$partition|$data"
    }
}
