package com.raven.app.core.model

fun SiteSectionSpec.toSiteFeedRoute(siteId: SiteId): RavenRoute.SiteFeed = FeedRequest(
    siteId = siteId,
    section = id,
    category = category.takeIf(String::isNotBlank),
    sort = defaultSort,
    mediaKind = mediaKind,
).toSiteFeedRoute(title)

/**
 * Converts a plugin [FeedRequest] into a Type-Safe [RavenRoute.SiteFeed].
 *
 * Carries the request's sort, starting page, media kind and include-tag set so share-link feeds
 * (e.g. an Iwara gallery search) land on the requested list instead of page 1 of the default feed.
 */
fun FeedRequest.toSiteFeedRoute(title: String? = null): RavenRoute.SiteFeed = RavenRoute.SiteFeed(
    siteId = siteId.value,
    section = section,
    category = category,
    query = query,
    scope = scope.name,
    title = title,
    sort = sort.takeUnless { it == FeedSort.DEFAULT }?.name,
    page = page.takeIf { it > 1 },
    mediaKind = mediaKind?.name,
    includeTags = advancedFilters.includeTags.distinct(),
)

enum class MediaDestination { VIDEO, AUDIO, NOVEL, READER, GALLERY }

/** Browse and library agree on media kind and serial chapters. Library may explicitly resume reading. */
fun MediaItem.destination(openReader: Boolean = false): MediaDestination = when {
    kind.isVideo -> MediaDestination.VIDEO
    kind.isAudio -> MediaDestination.AUDIO
    kind.isNovel -> MediaDestination.NOVEL
    openReader || isSerialChapter() -> MediaDestination.READER
    else -> MediaDestination.GALLERY
}
