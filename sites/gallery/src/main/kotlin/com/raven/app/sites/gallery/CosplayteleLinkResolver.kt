package com.raven.app.sites.gallery

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CossoraEmbed
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

/** Routes Cosplaytele articles, article video fragments, and direct Cossora embeds. */
internal class CosplayteleLinkResolver(private val engine: WordPressPhotoEngine) : LinkResolver {
    override fun canHandle(url: String): Boolean =
        engine.canHandle(url) || parseDirectCossoraEmbed(url) != null

    override fun canonicalize(url: String): String? {
        parseDirectCossoraEmbed(url)?.let { return it.embedUrl }
        val rawUri = GalleryUrlUtils.parseUri(url) ?: return null
        val fragment = rawUri.rawFragment?.trim().orEmpty()
        if (isVideoFragment(fragment)) {
            val canonicalArticle = engine.canonicalizePostUrl(url) ?: return null
            return "$canonicalArticle#${fragment.lowercase()}"
        }
        return engine.canonicalize(url)
    }

    override fun resolve(url: String): ResolvedLink? {
        parseDirectCossoraEmbed(url)?.let { embed ->
            return ResolvedLink.Video(
                siteId = SiteId.COSPLAYTELE,
                id = embed.id,
                canonicalUrl = embed.embedUrl,
            )
        }
        if (!engine.canHandle(url)) return null
        val normalized = UrlSanitizer.normalizeHttpsUrl(url, preserveFragment = true) ?: return null
        val uri = GalleryUrlUtils.parseUri(normalized) ?: return null
        val fragment = uri.rawFragment?.trim().orEmpty()
        if (isVideoFragment(fragment)) {
            val canonicalArticle = engine.canonicalizePostUrl(normalized) ?: return null
            val videoId = fragment.lowercase()
            return ResolvedLink.Video(
                siteId = SiteId.COSPLAYTELE,
                id = videoId,
                canonicalUrl = "$canonicalArticle#$videoId",
            )
        }
        return engine.resolve(url)
    }

    companion object {
        private val VIDEO_FRAGMENT_REGEX = Regex(
            "^video-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$",
            RegexOption.IGNORE_CASE,
        )
        private val COSSORA_EMBED_PATH_REGEX = Regex(
            "^/embed/([a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})/?$",
            RegexOption.IGNORE_CASE,
        )

        fun isVideoFragment(fragment: String): Boolean = VIDEO_FRAGMENT_REGEX.matches(fragment)

        fun parseDirectCossoraEmbed(rawUrl: String): CossoraEmbed? {
            val uri = GalleryUrlUtils.parseUri(rawUrl) ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            if (!uri.rawUserInfo.isNullOrEmpty()) return null
            val host = uri.host?.lowercase() ?: return null
            if (host != "cossora.stream" && host != "www.cossora.stream") return null
            val uuid = COSSORA_EMBED_PATH_REGEX.matchEntire(uri.rawPath.orEmpty())
                ?.groupValues?.get(1)?.lowercase()
                ?: return null
            return CossoraEmbed(
                id = "video-$uuid",
                embedUrl = "https://cossora.stream/embed/$uuid",
            )
        }
    }
}
