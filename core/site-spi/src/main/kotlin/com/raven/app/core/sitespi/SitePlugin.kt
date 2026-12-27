package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

/**
 * Declarative per-site pacing & rate-limit backoff policy consumed by `:core:network`
 * without hard-coding site IDs or hostnames outside `:sites:*`.
 */
data class SitePacingPolicy(
    val paceMediaRequests: Boolean = false,
    val rateLimitCooldownMs: Long = DEFAULT_RATE_LIMIT_COOLDOWN_MS,
    /**
     * Paces IMAGE requests to hosts matched by [SiteDescriptor.networkProfile.mediaDomains] at the
     * descriptor's image interval instead of the default light CDN stagger. Opt-in per site.
     */
    val paceImageHosts: Boolean = false,
) {
    companion object {
        const val DEFAULT_RATE_LIMIT_COOLDOWN_MS: Long = 5_000L
        val Default: SitePacingPolicy = SitePacingPolicy()
    }
}

/**
 * Composable site plugin SPI.
 * Each site exposes only the capabilities it truly supports; `null` indicates unsupported capability at the type level.
 */
interface SitePlugin {
    val descriptor: SiteDescriptor
    /** The public worker cannot validate the origins or protocol required by this adapter. */
    val requiresHostAdapter: Boolean get() = false
    val id: SiteId get() = descriptor.id

    /** Read only when packaging a trusted baseline or inspecting a signed worker. */
    val accountReads: AccountReadSpec? get() = null
    val accountWriter: AccountWriter? get() = null
    val accountFolders: AccountFolders? get() = null
    val feedSource: FeedSource? get() = null
    val videoSource: VideoSource? get() = null
    val gallerySource: GallerySource? get() = null
    val searchSource: SearchSource? get() = null
    val directorySource: DirectorySource? get() = null
    val seriesSource: SeriesSource? get() = null
    val novelSource: NovelSource? get() = null
    val commentSource: WorkCommentSource? get() = null
    suspend fun workFeatures(): WorkFeatures = WorkFeatures(comments = commentSource)
    val authProvider: AuthProvider get() = AuthProvider.None
    val linkResolver: LinkResolver? get() = null
    val hostRouter: HostRouter get() = HostRouter.Standard(descriptor.allHosts)
    val mediaTransportHook: MediaTransportHook get() = MediaTransportHook.None
    val imageUnscrambler: ImageUnscrambler get() = ImageUnscrambler.None
    val pacingPolicy: SitePacingPolicy get() = SitePacingPolicy.Default
}
