package com.raven.app.sites.gallery

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.CossoraAesProtocol
import com.raven.app.core.sitespi.CossoraEmbed
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.VideoSource
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Cosplaytele (`https://cosplaytele.com`) DUAL-MEDIA photo & embedded video plugin built
 * declaratively on [WordPressPhotoEngine].
 *
 * Key protocol invariants:
 * - Strict `#gallery-1` image isolation prevents trailing `.crp_related` recommendation thumbnails
 *   from leaking into the active photo set, while `.crp_related` populates `related` cleanly.
 * - Listing feeds prefer `<main>` when present so Flatsome header/footer slider widgets do not
 *   pollute category feeds.
 * - Articles may embed `https://cossora.stream/embed/<uuid>` HLS videos encrypted with AES-256-CBC
 *   ([CossoraAesProtocol]). Embedded videos stay strictly separate from gallery pages: they are
 *   surfaced via `GalleryDetail.embeddedVideos` AND playable via this plugin's [VideoSource].
 */
class CosplayteleSitePlugin(
    private val httpClient: HttpClientAdapter,
) : SitePlugin {

    internal val engine: WordPressPhotoEngine = WordPressPhotoEngine(
        config = createConfig(),
        httpClient = httpClient,
    )

    override val descriptor: SiteDescriptor = engine.descriptor
    override val feedSource: FeedSource = engine
    override val gallerySource: GallerySource = engine
    override val searchSource: SearchSource = engine

    override val videoSource: VideoSource = object : VideoSource {
        override suspend fun loadVideoDetail(url: String): VideoDetail =
            resolveEmbeddedVideo(url)
    }

    override val linkResolver: LinkResolver = object : LinkResolver {
        override fun canHandle(url: String): Boolean =
            engine.canHandle(url) || parseDirectCossoraEmbed(url) != null

        override fun canonicalize(url: String): String? {
            parseDirectCossoraEmbed(url)?.let { return it.embedUrl }
            val rawUri = GalleryUrlUtils.parseUri(url) ?: return null
            val fragment = rawUri.rawFragment?.trim().orEmpty()
            if (VIDEO_FRAGMENT_REGEX.matches(fragment)) {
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
            if (VIDEO_FRAGMENT_REGEX.matches(fragment)) {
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
    }

    override val mediaTransportHook: MediaTransportHook = object : MediaTransportHook {
        override fun extraMediaHeaders(url: String): Map<String, String> {
            val host = UrlSanitizer.extractHost(url) ?: return emptyMap()
            return if (UrlSanitizer.hostMatchesDomain(host, "cossora.stream")) {
                mapOf("Referer" to "https://cossora.stream/")
            } else {
                emptyMap()
            }
        }
    }

    private suspend fun resolveEmbeddedVideo(rawUrl: String): VideoDetail {
        // Direct Cossora embed URL support (`https://cossora.stream/embed/<uuid>`)
        val directEmbed = parseDirectCossoraEmbed(rawUrl)
        if (directEmbed != null) {
            val embedHtml = fetchEmbedHtml(directEmbed.embedUrl, referer = DESCRIPTOR.networkProfile.referer)
            val media = CossoraAesProtocol.parseEmbedHtml(embedHtml, SiteId.COSPLAYTELE)
            val stream = toHlsStream(media.streamUrl, media.qualityLabel)
            return VideoDetail(
                item = MediaItem(
                    siteId = SiteId.COSPLAYTELE,
                    id = directEmbed.id,
                    url = directEmbed.embedUrl,
                    kind = MediaKind.VIDEO,
                    title = "文章内视频",
                    coverUrl = media.posterUrl,
                ),
                description = "Cosplaytele 文章内嵌 Cossora 视频。",
                streams = listOf(stream),
            )
        }

        // Standard Cosplaytele article URL (`https://cosplaytele.com/<slug>/[#video-<uuid>]`)
        val normalized = UrlSanitizer.normalizeHttpsUrl(rawUrl, preserveFragment = true) ?: run {
            RavenLog.w(LOG_TAG, "invalid video URL=${LogRedactor.redactUrl(rawUrl)}")
            throw SiteException.ParseError("无法识别 Cosplaytele 视频地址", SiteId.COSPLAYTELE)
        }
        val canonicalArticle = engine.canonicalizePostUrl(normalized) ?: run {
            RavenLog.w(LOG_TAG, "unrecognized article URL=${LogRedactor.redactUrl(rawUrl)}")
            throw SiteException.ParseError("无法识别 Cosplaytele 文章地址", SiteId.COSPLAYTELE)
        }

        val (articleDoc, _) = engine.fetchDocument(canonicalArticle)
        val embeds = extractAllCossoraEmbeds(articleDoc)
        if (embeds.isEmpty()) {
            RavenLog.w(LOG_TAG, "article has no embedded videos url=${LogRedactor.redactUrl(canonicalArticle)}")
            throw SiteException.ParseError(
                message = "该文章未包含可播放的内嵌视频",
                siteId = SiteId.COSPLAYTELE,
            )
        }

        val requestedFragment = GalleryUrlUtils.parseUri(normalized)?.rawFragment?.trim().orEmpty()
        val selectedIndex: Int
        val selectedEmbed: CossoraEmbed
        if (VIDEO_FRAGMENT_REGEX.matches(requestedFragment)) {
            val idx = embeds.indexOfFirst { it.id.equals(requestedFragment, ignoreCase = true) }
            if (idx < 0) {
                RavenLog.w(LOG_TAG, "embedded video fragment=$requestedFragment not found url=${LogRedactor.redactUrl(canonicalArticle)}")
                throw SiteException.NotFound(
                    message = "未找到指定的内嵌视频",
                    siteId = SiteId.COSPLAYTELE,
                )
            }
            selectedIndex = idx
            selectedEmbed = embeds[idx]
        } else if (embeds.size == 1) {
            selectedIndex = 0
            selectedEmbed = embeds.single()
        } else {
            throw SiteException.ParseError(
                message = "该文章包含 ${embeds.size} 个内嵌视频，请先选择具体视频项",
                siteId = SiteId.COSPLAYTELE,
            )
        }

        val embedHtml = fetchEmbedHtml(selectedEmbed.embedUrl, referer = canonicalArticle)
        val media = CossoraAesProtocol.parseEmbedHtml(embedHtml, SiteId.COSPLAYTELE)
        val articleTitle = engine.extractDetailTitle(articleDoc)
        val galleryImages = engine.extractImages(articleDoc)
        val coverUrl = media.posterUrl.ifBlank { galleryImages.firstOrNull().orEmpty() }
        val metadata = engine.extractDetailMetadata(articleDoc)
        val related = engine.extractDetailRelated(articleDoc, canonicalArticle)
        val videoLabel = "文章内视频 ${selectedIndex + 1}"
        val videoUrl = "$canonicalArticle#${selectedEmbed.id}"

        return VideoDetail(
            item = MediaItem(
                siteId = SiteId.COSPLAYTELE,
                id = selectedEmbed.id,
                url = videoUrl,
                kind = MediaKind.VIDEO,
                title = "$articleTitle · $videoLabel",
                coverUrl = coverUrl,
                dateLabel = engine.extractDetailDate(articleDoc, canonicalArticle).ifBlank { null },
                author = metadata.authors.firstOrNull(),
                tags = metadata.tags,
            ),
            description = "$articleTitle 的文章内视频。图片请返回写真集阅读。",
            streams = listOf(toHlsStream(media.streamUrl, media.qualityLabel)),
            tags = metadata.tags,
            authors = metadata.authors,
            characters = metadata.characters,
            categories = metadata.categories,
            related = related,
        )
    }

    private suspend fun fetchEmbedHtml(embedUrl: String, referer: String): String {
        val response = httpClient.getText(
            url = embedUrl,
            siteId = SiteId.COSPLAYTELE,
            kind = SiteRequestKind.PAGE,
            headers = mapOf("Referer" to referer),
            allowCache = false,
        )
        val body = response.bodyText()
        val safeUrl = LogRedactor.redactUrl(embedUrl)
        return when (response.code) {
            in 200..299 -> {
                if (GalleryUrlUtils.isChallengeHtml(body, response.header("cf-mitigated"))) {
                    RavenLog.w(LOG_TAG, "Cossora embed challenge url=$safeUrl")
                    throw SiteException.Forbidden(
                        isChallenge = true,
                        message = "内嵌视频源触发浏览器验证，请稍后重试",
                        siteId = SiteId.COSPLAYTELE,
                    )
                }
                body
            }
            404 -> {
                RavenLog.w(LOG_TAG, "Cossora embed 404 url=$safeUrl")
                throw SiteException.NotFound("内嵌视频不存在或已失效 (HTTP 404)", SiteId.COSPLAYTELE)
            }
            429 -> {
                RavenLog.w(LOG_TAG, "Cossora embed 429 url=$safeUrl")
                throw SiteException.RateLimited(
                    retryAfterSeconds = response.retryAfterSeconds,
                    message = "内嵌视频源请求过于频繁，请稍后重试 (HTTP 429)",
                    siteId = SiteId.COSPLAYTELE,
                )
            }
            403 -> {
                val challenged = GalleryUrlUtils.isChallengeHtml(body, response.header("cf-mitigated"))
                RavenLog.w(LOG_TAG, "Cossora embed 403 challenge=$challenged url=$safeUrl")
                throw SiteException.Forbidden(
                    isChallenge = challenged,
                    message = if (challenged) "内嵌视频源触发浏览器验证 (HTTP 403)" else "内嵌视频源拒绝访问 (HTTP 403)",
                    siteId = SiteId.COSPLAYTELE,
                )
            }
            else -> {
                RavenLog.w(LOG_TAG, "Cossora embed HTTP ${response.code} url=$safeUrl")
                throw SiteException.Network("获取内嵌视频失败 (HTTP ${response.code})", SiteId.COSPLAYTELE)
            }
        }
    }

    private fun toHlsStream(streamUrl: String, qualityLabel: String): VideoStream = VideoStream(
        quality = qualityLabel,
        label = qualityLabel,
        url = streamUrl,
        isHls = true,
        mimeTypeHint = "application/vnd.apple.mpegurl",
        headers = mapOf("Referer" to "https://cossora.stream/"),
    )

    companion object {
        private const val LOG_TAG = "Cosplaytele"
        private val POST_PATH_REGEX = Regex("^/([^/]+?)(?:/\\d+)?/?$")
        private val TITLE_SUFFIX_REGEX = Regex("\\s*[-|–—]\\s*Cosplaytele(?:\\.com)?\\s*$", RegexOption.IGNORE_CASE)
        private val VIDEO_FRAGMENT_REGEX = Regex(
            "^video-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$",
            RegexOption.IGNORE_CASE,
        )
        private val COSSORA_EMBED_PATH_REGEX = Regex(
            "^/embed/([a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})/?$",
            RegexOption.IGNORE_CASE,
        )
        private val BLOCKQUOTE_KV_REGEX = Regex(
            "^(Cosplayer|Character|Appear\\s*In|Series|File\\s*Size)\\s*[:：]\\s*(.+)$",
            RegexOption.IGNORE_CASE,
        )
        private val BLOCKQUOTE_LINE_SPLIT_REGEX = Regex("<br\\s*/?>|</p>|</li>|\\r?\\n", RegexOption.IGNORE_CASE)
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val RESERVED_SEGMENTS: Set<String> = PostUrlRule.DEFAULT_RESERVED_SEGMENTS + setOf(
            "24-hours",
            "3-day",
            "7-day",
            "best-cosplayer",
            "explore-categories",
            "top-search",
        )

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SiteId.COSPLAYTELE,
            displayName = "Cosplaytele",
            shortName = "Cosplaytele",
            primaryKind = MediaKind.PHOTO,
            supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO),
            defaultHost = "cosplaytele.com",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.CHARACTERS,
                SiteCapability.RELATED,
                SiteCapability.DUAL_MEDIA,
                SiteCapability.STREAM_QUALITIES,
            ),
            feedSorts = listOf(FeedSort.NEWEST),
            sections = listOf(
                SiteSectionSpec(
                    id = "latest",
                    title = "最新更新",
                    subtitle = "刚发布的写真",
                    defaultSort = FeedSort.NEWEST,
                    mediaKind = MediaKind.PHOTO,
                ),
                SiteSectionSpec(
                    id = "cosplay",
                    title = "Cosplay",
                    category = "cosplay",
                    defaultSort = FeedSort.NEWEST,
                    mediaKind = MediaKind.PHOTO,
                ),
                SiteSectionSpec(
                    id = "cosplay-ero",
                    title = "Cosplay Ero",
                    category = "cosplay-ero",
                    defaultSort = FeedSort.NEWEST,
                    mediaKind = MediaKind.PHOTO,
                ),
                SiteSectionSpec(
                    id = "cosplay-nudee",
                    title = "Cosplay Nude",
                    category = "cosplay-nudee",
                    defaultSort = FeedSort.NEWEST,
                    mediaKind = MediaKind.PHOTO,
                ),
                SiteSectionSpec(
                    id = "video-cosplayyy",
                    title = "含视频写真",
                    subtitle = "带内嵌 Cossora 视频的写真",
                    category = "video-cosplayyy",
                    defaultSort = FeedSort.NEWEST,
                    mediaKind = MediaKind.PHOTO,
                ),
            ),
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG),
            networkProfile = SiteNetworkProfile(
                referer = "https://cosplaytele.com/",
                mediaReferer = "https://cosplaytele.com/",
                mediaDomains = setOf("cossora.stream"),
            ),
        )

        internal fun createConfig(): PhotoSiteConfig = PhotoSiteConfig(
            descriptor = DESCRIPTOR,
            routeScheme = PhotoRouteScheme.WordPressPath(),
            postUrlRule = PostUrlRule(
                pathRegex = POST_PATH_REGEX,
                canonicalBuilder = { baseUrl, match -> "$baseUrl/${match.groupValues[1]}/" },
                postIdExtractor = { match -> match.groupValues[1] },
                contentPageUrlBuilder = { canonical, page ->
                    if (page <= 1) canonical else "${canonical.trimEnd('/')}/$page/"
                },
                reservedFirstSegments = RESERVED_SEGMENTS,
            ),
            cardSpec = CardSpec(
                itemSelectors = listOf("div.col.post-item"),
                linkSelectors = listOf("h5.post-title a[href]", "a.plain[href]"),
                thumbSelectors = listOf("img.wp-post-image", "img"),
                primaryContainerSelector = "main",
                dateSelector = "time",
            ),
            imageSpec = ImageExtractionSpec.DomImages(
                // Strict #gallery-1 isolation: prevents trailing .crp_related thumbnails from mixing into the set.
                containerSelectors = listOf("div#gallery-1", "div.entry-content", "article"),
                imageSelector = "figure a[href], img",
                strictPrimaryContainer = true,
                allowedUrlSubstrings = setOf("cosplaytele.com/wp-content/uploads"),
                preferAnchorHref = true,
            ),
            metadataSpec = DetailMetadataSpec(
                titleSuffixRegex = TITLE_SUFFIX_REGEX,
                customMetadataExtractor = ::extractCosplayteleMetadata,
                relatedExtractor = ::extractRelatedGalleries,
            ),
            embeddedVideoExtractor = ::extractEmbeddedVideoItems,
        )

        internal fun parseDirectCossoraEmbed(rawUrl: String): CossoraEmbed? {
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

        internal fun extractAllCossoraEmbeds(doc: Document): List<CossoraEmbed> {
            val embeds = LinkedHashMap<String, CossoraEmbed>()
            for (embed in CossoraAesProtocol.extractEmbeds(doc.outerHtml())) {
                embeds.putIfAbsent(embed.id, embed)
            }
            for (frame in doc.select("iframe[src], iframe[data-src], iframe[data-lazy-src]")) {
                val candidateUrls = listOf(
                    frame.absUrl("src").ifBlank { frame.attr("src") },
                    frame.attr("data-src"),
                    frame.attr("data-lazy-src"),
                )
                for (raw in candidateUrls) {
                    val normalized = GalleryUrlUtils.resolveAbsoluteUrl(raw, DESCRIPTOR.baseUrl) ?: raw
                    val embed = parseDirectCossoraEmbed(normalized) ?: continue
                    embeds.putIfAbsent(embed.id, embed)
                }
            }
            return embeds.values.toList()
        }

        internal fun extractEmbeddedVideoItems(
            doc: Document,
            canonicalUrl: String,
            articleTitle: String,
            coverUrl: String,
        ): List<MediaItem> {
            val baseArticleUrl = canonicalUrl.substringBefore('#')
            return extractAllCossoraEmbeds(doc).mapIndexed { index, embed ->
                MediaItem(
                    siteId = SiteId.COSPLAYTELE,
                    id = embed.id,
                    url = "$baseArticleUrl#${embed.id}",
                    kind = MediaKind.VIDEO,
                    title = "文章内视频 ${index + 1}",
                    coverUrl = coverUrl,
                    extra = mapOf(
                        "embedUrl" to embed.embedUrl,
                        "articleUrl" to baseArticleUrl,
                        "articleTitle" to articleTitle,
                    ),
                )
            }
        }

        private fun extractRelatedGalleries(
            doc: Document,
            baseUrl: String,
            @Suppress("UNUSED_PARAMETER") canonicalUrl: String,
        ): List<MediaItem> = doc.select(".crp_related li a[href], .crp_related a.crp_link[href]").mapNotNull { anchor ->
            val rawHref = anchor.absUrl("href").ifBlank { anchor.attr("href") }
            val resolved = GalleryUrlUtils.resolveAbsoluteUrl(rawHref, baseUrl) ?: return@mapNotNull null
            val uri = GalleryUrlUtils.parseUri(resolved) ?: return@mapNotNull null
            if (!uri.scheme.equals("https", ignoreCase = true)) return@mapNotNull null
            if (!DESCRIPTOR.matchesHost(uri.host.orEmpty())) return@mapNotNull null
            val match = POST_PATH_REGEX.matchEntire(uri.rawPath.orEmpty()) ?: return@mapNotNull null
            val slug = match.groupValues[1]
            if (slug.lowercase(Locale.ROOT) in RESERVED_SEGMENTS) return@mapNotNull null
            val canonical = "${DESCRIPTOR.baseUrl}/$slug/"
            val img = anchor.selectFirst("img")
            val title = GalleryUrlUtils.cleanHtmlText(
                img?.attr("title").orEmpty()
                    .ifBlank { anchor.selectFirst(".crp_title")?.text().orEmpty() }
                    .ifBlank { anchor.attr("title") }
                    .ifBlank { img?.attr("alt").orEmpty() }
                    .ifBlank { anchor.text() },
            )
            if (title.isBlank()) return@mapNotNull null
            val coverUrl = img?.let { GalleryUrlUtils.extractImgElementUrl(it, baseUrl) }.orEmpty()
            MediaItem(
                siteId = SiteId.COSPLAYTELE,
                id = slug,
                url = canonical,
                kind = MediaKind.PHOTO,
                title = title,
                coverUrl = coverUrl,
                coverAspectRatio = GalleryUrlUtils.extractAspectRatio(img),
                pageCount = WordPressPhotoCardParser.extractPhotoCountFromTitle(title),
            )
        }

        private fun extractCosplayteleMetadata(doc: Document, baseUrl: String): ExtractedGalleryMetadata {
            val authors = mutableListOf<AuthorRef>()
            val characters = mutableListOf<TagRef>()
            val tags = mutableListOf<TagRef>()
            val categories = mutableListOf<TagRef>()
            var fileSize: String? = null

            val root = (doc.selectFirst("article") ?: doc.body()).clone()
            for (exclude in ImageExtractionSpec.DEFAULT_EXCLUDED_CONTAINERS) {
                root.select(exclude).remove()
            }

            // Parse Cosplaytele info blockquote lines (e.g., "Cosplayer: <a href=...>Name</a>", "Character: ...", "Appear In: ...")
            for (blockquote in root.select("blockquote")) {
                val lines = BLOCKQUOTE_LINE_SPLIT_REGEX.split(blockquote.html())
                for (rawLine in lines) {
                    val fragment = Jsoup.parseBodyFragment(rawLine, baseUrl)
                    val text = GalleryUrlUtils.cleanHtmlText(fragment.text())
                    val match = BLOCKQUOTE_KV_REGEX.matchEntire(text) ?: continue
                    val key = match.groupValues[1].lowercase(Locale.ROOT)
                    val value = match.groupValues[2].trim()
                    if (value.isBlank()) continue
                    val lineAnchor = fragment.selectFirst("a[href]")
                    val lineHref = lineAnchor?.let { a ->
                        GalleryUrlUtils.resolveAbsoluteUrl(a.absUrl("href").ifBlank { a.attr("href") }, baseUrl)
                    }.orEmpty()
                    val slug = lineHref.takeIf { it.isNotBlank() }
                        ?.let { GalleryUrlUtils.parseUri(it) }
                        ?.let { GalleryUrlUtils.pathSegments(it).lastOrNull() }
                        ?.takeIf { it.isNotBlank() }
                        ?: value.lowercase(Locale.ROOT).replace(WHITESPACE_REGEX, "-")

                    when {
                        key.startsWith("cosplayer") -> {
                            authors += AuthorRef(id = slug, name = value, role = "cosplayer", url = lineHref)
                        }
                        key.startsWith("character") -> {
                            characters += TagRef(slug = slug, label = value, namespace = "character", url = lineHref)
                        }
                        key.startsWith("appear") || key.startsWith("series") -> {
                            tags += TagRef(slug = slug, label = value, namespace = "series", url = lineHref)
                        }
                        key.startsWith("file") -> {
                            fileSize = WordPressPhotoDetailParser.FILE_SIZE_REGEX.find(value)?.value ?: value
                        }
                    }
                }
            }

            for (anchor in root.select("a[rel~=\"category\"], .cat-links a[href], a[href*=\"/category/\"]")) {
                val label = GalleryUrlUtils.cleanHtmlText(anchor.text())
                if (label.isBlank()) continue
                val href = GalleryUrlUtils.resolveAbsoluteUrl(anchor.absUrl("href").ifBlank { anchor.attr("href") }, baseUrl).orEmpty()
                val slug = GalleryUrlUtils.parseUri(href)?.let { GalleryUrlUtils.pathSegments(it).lastOrNull() }
                    ?: label.lowercase(Locale.ROOT).replace(WHITESPACE_REGEX, "-")
                categories += TagRef(slug = slug, label = label, namespace = "category", url = href)
            }

            for (anchor in root.select("a[rel=\"tag\"], .tags-links a[href], a[href*=\"/tag/\"]")) {
                val label = GalleryUrlUtils.cleanHtmlText(anchor.text())
                if (label.isBlank()) continue
                val href = GalleryUrlUtils.resolveAbsoluteUrl(anchor.absUrl("href").ifBlank { anchor.attr("href") }, baseUrl).orEmpty()
                val slug = GalleryUrlUtils.parseUri(href)?.let { GalleryUrlUtils.pathSegments(it).lastOrNull() }
                    ?: label.lowercase(Locale.ROOT).replace(WHITESPACE_REGEX, "-")
                tags += TagRef(slug = slug, label = label, namespace = "tag", url = href)
            }

            return ExtractedGalleryMetadata(
                tags = tags.distinctBy { it.slug.lowercase(Locale.ROOT) },
                authors = authors.distinctBy { it.name.lowercase(Locale.ROOT) },
                characters = characters.distinctBy { it.label.lowercase(Locale.ROOT) },
                categories = categories.distinctBy { it.slug.lowercase(Locale.ROOT) },
                fileSizeLabel = fileSize ?: WordPressPhotoDetailParser.FILE_SIZE_REGEX.find(doc.title())?.value,
            )
        }
    }
}
