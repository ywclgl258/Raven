package com.raven.app

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.CatalogSite
import com.raven.app.core.sitespi.CommentInteractions
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.core.sitespi.NovelSource
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteWire
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentRequest
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.WorkDeclaration
import com.raven.app.core.sitespi.WorkFeatures
import com.raven.app.core.sitespi.WorkReplySource
import com.raven.app.core.sitespi.requireSignedUrl
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

private fun SiteDescriptor.checkLegacyUrl(url: String, media: Boolean = false) {
    require(url.length in 1..8192)
    val uri = URI.create(url)
    val host = requireNotNull(uri.host)
    require(uri.scheme == "https" && uri.rawAuthority == host)
    require(if (media) matchesMediaHost(host) else matchesRequestHost(host))
}

internal fun publicSiteRequest(
    descriptor: SiteDescriptor,
    kind: String,
    url: String,
    signedOrigins: Boolean = false,
): SiteHttpRequest {
    if (signedOrigins) descriptor.requireSignedUrl(url) else descriptor.checkLegacyUrl(url)
    val type = SiteRequestKind.valueOf(kind)
    require(type == SiteRequestKind.PAGE || type == SiteRequestKind.API)
    return SiteHttpRequest(
        url = url,
        siteId = descriptor.id,
        kind = type,
        followRedirects = false,
        allowCookies = false,
        allowCache = false,
        allowRetry = false,
        sessionScope = RequestSessionScope.ISOLATED,
        maxResponseBytes = SiteWire.MAX_BODY.toLong(),
    )
}

/** The installed adapter owns identity, challenge handling and credential storage. */
internal class PublicSitePlugin(
    private val host: SitePlugin,
    private val needsHost: () -> Boolean,
    override val authProvider: AuthProvider = host.authProvider,
    private val onWorkerIncompatible: () -> Unit = {},
    private val signedOrigins: Boolean = (host as? CatalogSite)?.ownsOrigins == true,
    private val call: suspend (String, String) -> String,
) : SitePlugin by host {
    override val accountWriter get() = null
    private val standalone = host is CatalogSite

    private fun SiteDescriptor.checkUrl(url: String, media: Boolean = false) {
        require(url.length in 1..8192)
        if (signedOrigins) requireSignedUrl(url, media) else checkLegacyUrl(url, media)
    }
    private val kinds = host.descriptor.supportedKinds

    private fun <S : Any> adapt(
        source: S?, supported: Boolean, workerOnly: Boolean = standalone, wrap: (S?) -> S,
    ): S? =
        if (source != null || workerOnly && supported) wrap(source) else null

    override val feedSource = adapt(host.feedSource, true) { source ->
        object : FeedSource {
            override val supportedHomeKinds = source?.supportedHomeKinds.orEmpty()

            override suspend fun loadHome(language: ComicLanguage, mediaKind: MediaKind): HomeFeed =
                if (useHostEntry("TYPED_HOME", source != null)) {
                    requireNotNull(source).loadHome(language, mediaKind)
                } else {
                    loadHome(language)
                }

            override fun homeUpdates(language: ComicLanguage, mediaKind: MediaKind?) = flow {
                val useUpdates = useHostEntry("HOME_UPDATES", source != null) {
                    flag(mediaKind != null)
                    if (source != null) hostRestrictions()
                }
                if (useUpdates) {
                    emitAll(requireNotNull(source).homeUpdates(language, mediaKind))
                } else {
                    emit(loadHome(language))
                }
            }

            override fun supportedSorts(request: FeedRequest) = source?.supportedSorts(request) ?: descriptor.feedSorts

            override suspend fun loadHome(language: ComicLanguage): HomeFeed =
                source.attempt({ loadHome(language) }) {
                    val home = query<HomeFeed>("home", FeedRequest(id, language = language))
                    require(home.siteId == id)
                    checkItems(home.heroItems)
                    home.primaryFeedPage?.let { checkItems(it.items) }
                    home.primaryFeedRequest?.let { require(it.siteId == id) }
                    home.sections.forEach { section ->
                        checkItems(section.items)
                        section.seeAllRequest?.let { require(it.siteId == id) }
                    }
                    home
                }

            override suspend fun loadFeed(request: FeedRequest): FeedPage {
                val useHost = useHostEntry("FEED", source != null) {
                    flag(descriptor.sections.any { it.id == request.section && it.requiresAuth })
                }
                if (useHost) return requireNotNull(source).loadFeed(request)
                return source.attempt({ loadFeed(request) }) { page("feed", request) }
            }
        }
    }

    override val searchSource = adapt(host.searchSource, descriptor.hasCapability(SiteCapability.SEARCH)) { source ->
        object : SearchSource {
            override val supportedMediaKinds = source?.supportedMediaKinds ?: emptySet()
            override val supportedScopes = source?.supportedScopes ?: descriptor.searchScopes.toSet()
            override val supportedFilters = source?.supportedFilters ?: descriptor.supportedFilters
            override val supportsExcludeTags = source?.supportsExcludeTags
                ?: descriptor.hasCapability(SiteCapability.SERVER_EXCLUDE_TAGS)
            override val isDirectorySearch = source?.isDirectorySearch ?: false
            override val searchQueryProfile = source?.searchQueryProfile ?: SearchQueryProfile()
            override fun supportsExcludeTags(scope: SearchScope) =
                source?.supportsExcludeTags(scope) ?: super.supportsExcludeTags(scope)
            override fun isDirectorySearch(scope: SearchScope) =
                source?.isDirectorySearch(scope) ?: super.isDirectorySearch(scope)
            override fun supportedSearchSorts(scope: SearchScope) = source?.supportedSearchSorts(scope) ?: descriptor.feedSorts

            override suspend fun search(request: FeedRequest): FeedPage =
                source.attempt({ search(request) }) {
                    page("search", request).also { result ->
                        host.gallerySource?.imageCounts?.remember(result.items.filter { item ->
                            (host.linkResolver?.resolve(item.url) as? ResolvedLink.Gallery)?.id == item.id
                        })
                    }
                }
        }
    }

    private val inspection = Mutex()
    private var inspectedWork: WorkFeatures? = null

    override suspend fun workFeatures(): WorkFeatures = inspection.withLock {
        inspectedWork?.let { return it }
        val base = host.workFeatures()
        val extended: WorkDeclaration?
        val declaration = try {
            extended = inspectWork(WorkDeclaration.INSPECT)
            extended ?: inspectWork(WorkDeclaration.INSPECT_V2)
                ?: inspectWork(WorkDeclaration.LEGACY_INSPECT)
                ?: return base.also { inspectedWork = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (failure is SiteException.Cancelled) throw failure
            RavenLog.w("SiteWorker", "Cannot inspect work features for $id (${failure.javaClass.simpleName})")
            return base
        }
        val targets = extended != null && (declaration.options.localLikes || declaration.replies ||
            declaration.workActions.isNotEmpty() || declaration.chapterActions.isNotEmpty())
        val source = if (declaration.pagedComments) workerComments(base.comments, targets) else base.comments
        val chapters = if (declaration.chapterComments) {
            workerComments(base.chapterComments, targets, chapter = true)
        } else base.chapterComments
        val interactions = when {
            signedOrigins || !id.isLive -> null
            canUseWorker() -> workerInteractions(declaration, base.interactions?.replies)
            else -> base.interactions?.takeIf {
                it.options.localLikes && it.work.isEmpty() && it.chapter.isEmpty() && it.replies == null
            }
        }
        WorkFeatures(declaration.layout, source, chapters, interactions).also { inspectedWork = it }
    }

    private suspend fun inspectWork(version: String): WorkDeclaration? {
        val reply = call("inspect", version)
        require(reply.length <= 65536)
        val json = Json.parseToJsonElement(reply).jsonObject
        if ("siteId" in json) return Json.decodeFromJsonElement<WorkDeclaration>(json).also { require(it.siteId == id) }
        require(Json.decodeFromJsonElement<SiteDescriptor>(json).id == id)
        return null
    }

    private enum class Route { START, WORKER, HOST, ACCEPT, PROPAGATE, INDEX_ERROR, PARSE_ERROR, DISABLE_AND_HOST }

    private fun route(event: String, hasAdapter: Boolean, facts: RustParsers.Packet.() -> Unit = {}): Route =
        checkNotNull(RustParsers.request(874, {
            text(event)
            flag(hasAdapter)
            facts()
        }) { Route.valueOf(text()) }) { "Rust public site route unavailable" }

    // A special host entry bypasses the public attempt, including its session lookup and fallback.
    private fun useHostEntry(
        event: String,
        hasAdapter: Boolean,
        facts: RustParsers.Packet.() -> Unit = {},
    ): Boolean = when (val action = route(event, hasAdapter, facts)) {
        Route.HOST -> true
        Route.START -> false
        else -> error("Unexpected public site entry action: $action")
    }

    private fun RustParsers.Packet.hostRestrictions() {
        flag(needsHost())
        flag(host.requiresHostAdapter)
        flag(descriptor.networkProfile.requiresAuthGate)
        flag(authProvider.requiresAuthGate)
        flag(authProvider.mode == AuthMode.AgeConfirmation)
    }

    private fun canUseWorker(hasAdapter: Boolean = true): Boolean {
        val action = route("START", hasAdapter) {
            if (hasAdapter) hostRestrictions()
        }
        return when (action) {
            Route.WORKER -> true
            Route.HOST -> false
            else -> error("Unexpected public site start action: $action")
        }
    }

    private fun workerInteractions(declaration: WorkDeclaration, fallback: WorkReplySource?): CommentInteractions? {
        val work = declaration.workActions.takeIf { declaration.pagedComments }.orEmpty()
        val chapter = declaration.chapterActions.takeIf { declaration.chapterComments }.orEmpty()
        if (work.isEmpty() && chapter.isEmpty() && !declaration.options.localLikes) return null
        val replies = if (declaration.pagedComments && declaration.replies) WorkReplySource { url, parent, offset ->
            descriptor.checkUrl(url)
            val request = WorkCommentRequest(url, offset, replyId = parent, includeTargets = true)
            fallback.attempt({ loadReplies(url, parent, offset) }) { commentPage(request) }
        } else null
        return CommentInteractions(work, chapter, declaration.options, replies) { command ->
            descriptor.checkUrl(command.url)
            // A failed response may still have committed. Never use the read fallback for a write.
            check(canUseWorker())
            check(call(WorkDeclaration.INTERACT, Json.encodeToString(command)) == "true")
        }
    }

    private fun workerComments(base: WorkCommentSource?, targets: Boolean, chapter: Boolean = false) =
        WorkCommentSource { url, offset ->
            descriptor.checkUrl(url)
            val request = WorkCommentRequest(url, offset, chapter, includeTargets = targets)
            base.attempt({ loadComments(url, offset) }) { commentPage(request) }
        }

    private suspend fun commentPage(request: WorkCommentRequest): WorkCommentPage {
        val reply = call(WorkDeclaration.COMMENTS, Json.encodeToString(request))
        val page = Json.decodeFromString<WorkCommentPage>(reply)
        require(page.comments.size <= 100 && (page.nextOffset?.let { it > request.offset } != false))
        require((page.total ?: 0) >= 0)
        page.targets?.let { require(page.comments.map { it.id }.containsAll(it.replyCounts.keys)) }
        page.comments.forEach { comment ->
            require(comment.id.isNotBlank() && comment.body.isNotBlank())
            media(comment.avatarUrl)
        }
        return page
    }

    private val catalogPages = object : GallerySource {
        override suspend fun loadGalleryDetail(url: String): GalleryDetail =
            detail<GalleryDetail>("gallery", url).also(::checkDetail)

        override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage {
            require(detail.item.siteId == id)
            val page = detail.pages.firstOrNull { it.index == pageIndex }
                ?: throw SiteException.ParseError("图集缺少对应页面", id)
            if (page.imageUrl.isNotBlank() && !forceReload) return page
            return resolvePageImage(page.pageUrl, forceReload = forceReload).copy(index = pageIndex)
        }

        override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage =
            host.gallerySource.attempt({ resolvePageImage(pageUrl, preferOriginal, forceReload) }) {
                detail<GalleryPage>("image", pageUrl).also(::checkImage)
            }
    }

    override val gallerySource = adapt(host.gallerySource, kinds.any { it.isGallery }) { source ->
        object : GallerySource by (source ?: catalogPages) {
            override suspend fun loadGalleryDetail(url: String): GalleryDetail {
                val album = (host.linkResolver?.resolve(url) as? ResolvedLink.Gallery)?.id
                val useHost = useHostEntry("GALLERY", source != null) {
                    flag(album != null && GalleryUnlockCache.peek(id, album) != null)
                }
                if (useHost) return requireNotNull(source).loadGalleryDetail(url)
                val result = source.attempt({ loadGalleryDetail(url) }) { catalogPages.loadGalleryDetail(url) }
                // Do not retry a verified mismatch through another adapter or return an older partial result.
                imageCounts?.check(album ?: result.item.id, result)
                return result
            }
        }
    }

    override val directorySource = adapt(
        host.directorySource, descriptor.hasCapability(SiteCapability.DIRECTORY),
        workerOnly = standalone || descriptor.sections.any { it.isDirectory },
    ) { source ->
        object : DirectorySource {
            override fun loadedOnly(section: String) = source?.loadedOnly(section) == true
            override fun filterLoadedPages(section: String) = source?.filterLoadedPages(section) == true
            override fun directorySections() = (source?.directorySections().orEmpty() + descriptor.sections.filter { it.isDirectory })
                .distinctBy { it.id }

            override suspend fun loadDirectory(section: String, page: Int, query: String?): List<DirectoryEntry> =
                source.attempt({ loadDirectory(section, page, query) }) {
                    val request = FeedRequest(id, section = section, page = page, query = query)
                    val entries = query<List<DirectoryEntry>>("directory", request)
                    entries.forEach {
                        require(it.siteId == id)
                        descriptor.checkUrl(it.url)
                        it.feedRequest?.let { destination ->
                            require(destination.siteId == id)
                            require(descriptor.sections.none { section ->
                                section.id == destination.section && (section.requiresAuth || section.accountList != null)
                            })
                        }
                        media(it.coverUrl)
                    }
                    entries
                }
        }
    }

    override val seriesSource = adapt(host.seriesSource, kinds.any { it.isSerialComic }) { source ->
        object : SeriesSource {
            override suspend fun loadChapters(seriesId: String): List<MediaItem> =
                source.attempt({ loadChapters(seriesId) }, truncationAware = true) {
                    if ("://" in seriesId) descriptor.checkUrl(seriesId)
                    Json.decodeFromString<List<MediaItem>>(call("series", seriesId)).also(::checkItems)
                }
        }
    }

    override val videoSource = adapt(host.videoSource, kinds.any { it.isVideo || it.isAudio }) { source ->
        object : VideoSource {
            override suspend fun retryPlaybackSource(url: String, sourceId: String) =
                source?.retryPlaybackSource(url, sourceId)

            override suspend fun refreshStreams(url: String) = source?.refreshStreams(url) ?: super.refreshStreams(url)
            override suspend fun refreshDownloadStreams(url: String) =
                source?.refreshDownloadStreams(url) ?: super.refreshDownloadStreams(url)

            override suspend fun loadVideoDetail(url: String): VideoDetail =
                source.attempt({ loadVideoDetail(url) }) { workerVideo(url) }

            override fun playbackDetails(url: String) = flow {
                val details = source.attempt({ playbackDetails(url) }) { flowOf(workerVideo(url)) }
                emitAll(details)
            }

            private suspend fun workerVideo(url: String) = detail<VideoDetail>("video", url).also(::checkVideo)
        }
    }

    override val novelSource = adapt(host.novelSource, kinds.any { it.isNovel }) { source ->
        object : NovelSource {
            override suspend fun loadNovelDetail(url: String): NovelDetail =
                source.attempt({ loadNovelDetail(url) }) { detail<NovelDetail>("novel", url).also(::checkNovel) }

            override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent {
                val useHost = useHostEntry("CHAPTER", source != null) {
                    flag(source?.requiresHostChapterDecoder == true)
                }
                if (useHost) return requireNotNull(source).loadChapterContent(chapterUrl)
                return source.attempt({ loadChapterContent(chapterUrl) }) {
                    detail<NovelChapterContent>("chapter", chapterUrl).also(::checkContent)
                }
            }

            override suspend fun loadVolumeChapters(volumeUrl: String): List<NovelChapterRef> =
                source.attempt({ loadVolumeChapters(volumeUrl) }) {
                    detail<List<NovelChapterRef>>("volume", volumeUrl).also(::checkChapters)
                }
        }
    }

    private suspend inline fun <reified T> detail(operation: String, url: String): T {
        descriptor.checkUrl(url)
        return Json.decodeFromString(call(operation, url))
    }

    private suspend fun <S : Any, T> S?.attempt(
        fallback: suspend S.() -> T,
        truncationAware: Boolean = false,
        run: suspend () -> T,
    ): T {
        val hasAdapter = this != null
        if (!canUseWorker(hasAdapter)) return requireNotNull(this).fallback()
        val value: T
        val hostRequired: Boolean
        try {
            value = run()
            hostRequired = hasAdapter && needsHost()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            handleReadFailure(failure, hasAdapter, truncationAware)
            return requireNotNull(this).fallback()
        }
        // A bridge failure must never look like a bad reply or trigger a second read.
        return when (val action = route("SUCCESS", hasAdapter) { if (hasAdapter) flag(hostRequired) }) {
            Route.ACCEPT -> value
            Route.HOST -> requireNotNull(this).fallback()
            else -> error("Unexpected public site success action: $action")
        }
    }

    private fun handleReadFailure(failure: Exception, hasAdapter: Boolean, truncationAware: Boolean) {
        val action = when (failure) {
            is SiteException.Cancelled -> route("CANCELLED", hasAdapter)
            is SiteException.TruncatedCatalog -> route("TRUNCATED", hasAdapter) { flag(truncationAware) }
            is IndexFailure -> route("INDEX_FAILURE", hasAdapter)
            is SiteException -> route("SITE_ERROR", hasAdapter)
            else -> route("INVALID_REPLY", hasAdapter)
        }
        when (action) {
            Route.PROPAGATE -> throw failure
            Route.INDEX_ERROR -> throw (failure as IndexFailure).error
            Route.PARSE_ERROR -> throw SiteException.ParseError("站点插件解析失败", id, failure)
            Route.DISABLE_AND_HOST -> onWorkerIncompatible()
            Route.HOST -> Unit
            else -> error("Unexpected public site failure action: $action")
        }
        RavenLog.w("SiteWorker", "Using built-in adapter for $id (${failure.javaClass.simpleName})")
    }

    private suspend inline fun <reified T> query(operation: String, request: FeedRequest): T {
        require(request.siteId == id)
        val filters = request.advancedFilters
        val scoped = request.copy(advancedFilters = filters.copy(siteLanguages = filters.siteLanguages.filterKeys { it == id }))
        return Json.decodeFromString(call(operation, Json.encodeToString(scoped)))
    }

    private suspend fun page(operation: String, request: FeedRequest) =
        query<FeedPage>(operation, request).also { checkItems(it.items) }

    private fun checkItems(items: List<MediaItem>) {
        require(items.size <= 1000)
        items.forEach { item ->
            require(item.siteId == id && item.id.isNotBlank() && item.kind in descriptor.supportedKinds)
            descriptor.checkUrl(item.url)
            media(item.coverUrl)
            media(item.previewUrl)
            item.extra.forEach { (key, value) ->
                if (key.endsWith("Url", ignoreCase = true) || key == "imageReferer" || (key != "summary" && "://" in value)) {
                    media(value)
                }
            }
            item.author?.let(::author)
            item.tags.forEach(::tag)
        }
    }

    private fun checkNovel(novel: NovelDetail) {
        checkItems(listOf(novel.item) + novel.related)
        novel.authors.forEach(::author)
        novel.tags.forEach(::tag)
        novel.volumes.forEach { volume ->
            media(volume.coverUrl)
            if (volume.detailUrl.isNotEmpty()) descriptor.checkUrl(volume.detailUrl)
            checkChapters(volume.chapters)
        }
    }

    private fun checkChapters(chapters: List<NovelChapterRef>) {
        chapters.forEach { descriptor.checkUrl(it.url) }
    }

    private fun checkContent(chapter: NovelChapterContent) {
        require(chapter.siteId == id)
        listOfNotNull(chapter.url, chapter.prevChapterUrl, chapter.nextChapterUrl).forEach { descriptor.checkUrl(it) }
        chapter.blocks.filterIsInstance<NovelContentBlock.Image>().forEach {
            media(it.url)
            if (it.referer.isNotEmpty()) descriptor.checkUrl(it.referer)
        }
    }

    private fun checkVideo(video: VideoDetail) {
        checkItems(listOf(video.item) + video.related)
        video.authors.forEach(::author)
        (video.tags + video.categories + video.characters).forEach(::tag)
        video.comments.forEach { media(it.avatarUrl) }
        media(video.seekPreviewVttUrl)
        video.externalPlayers.forEach { descriptor.checkUrl(it.url) }
        (video.streams + video.downloadStreams).forEach { stream ->
            descriptor.checkUrl(stream.url, media = true)
            stream.subtitles.forEach { media(it.url) }
            stream.headers.forEach { (name, value) ->
                require(name.equals("Referer", true) || name.equals("Origin", true))
                descriptor.checkUrl(value)
            }
        }
    }

    private fun checkDetail(detail: GalleryDetail) {
        checkItems(listOf(detail.item) + detail.related + detail.embeddedVideos)
        detail.tags.forEach(::tag)
        detail.characters.forEach(::tag)
        detail.categories.forEach(::tag)
        detail.authors.forEach(::author)
        detail.comments.forEach { media(it.avatarUrl) }
        detail.chaptersUrl?.let { descriptor.checkUrl(it) }
        media(detail.archiveDownloadUrl)
        // Older public parsers can turn an empty serial catalogue into a phantom first page.
        if (detail.item.kind == MediaKind.SERIAL_COMIC && detail.item.pageCount == 0 && detail.pageCount > 0 &&
            detail.pages.isEmpty() && detail.chaptersUrl.isNullOrBlank()
        ) {
            throw SiteException.ParseError("作品页数与章节目录不一致", id)
        }
        require(detail.pageCount in 0..10000 && detail.pages.size <= 10000)
        detail.pages.forEach(::checkImage)
    }

    private fun checkImage(page: GalleryPage) {
        media(page.pageUrl)
        media(page.imageUrl)
        media(page.thumbUrl)
        media(page.originalImageUrl)
    }

    private fun media(url: String?) {
        if (!url.isNullOrEmpty()) descriptor.checkUrl(url, media = true)
    }

    private fun author(author: AuthorRef) {
        if (author.url.isNotEmpty()) descriptor.checkUrl(author.url)
        media(author.avatarUrl)
    }

    private fun tag(tag: TagRef) {
        if (tag.url.isNotEmpty()) descriptor.checkUrl(tag.url)
    }
}
