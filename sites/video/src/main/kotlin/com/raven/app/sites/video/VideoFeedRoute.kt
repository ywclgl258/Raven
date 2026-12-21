package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest

/** Only public filters and descriptor keys cross JNI. The origin stays with the site. */
internal enum class VideoFeedRoute(private val operation: Int) {
    Hanime(154),
    Missav(155),
    R34v(156),
    Pornhub(157),
    PornhubAuthors(158),
    Rouvideo(159),
    Iwara(160),
    Cospie(161),
    Hohoj(162),
    JavMenu(163),
    LeakGallery(164),
    Huazi(165),
    MxFuns(166),
    JavGuru(167),
    Xasiat(168),
    ;

    fun url(request: FeedRequest, baseUrl: String, options: RustParsers.Packet.() -> Unit = {}): String? =
        RustParsers.request(operation, {
            writeFilters(request)
            options()
        }) { readUrl(baseUrl) }

    fun authorUrls(request: FeedRequest, baseUrl: String): List<String>? =
        RustParsers.request(operation, { writeFilters(request) }) {
            buildList {
                while (hasRemaining()) add(readUrl(baseUrl))
            }
        }

    private fun RustParsers.Frame.readUrl(baseUrl: String): String {
        val path = text()
        require(path.startsWith('/') && !path.startsWith("//") && path.none { it == '\\' || it == '\r' || it == '\n' })
        return baseUrl.trimEnd('/') + path
    }

    private fun RustParsers.Packet.writeFilters(request: FeedRequest) {
        text(request.query.orEmpty())
        text(request.section.orEmpty())
        text(request.category.orEmpty())
        text(request.scope.name)
        text(request.sort.name)
        int(request.page)
        val filters = request.advancedFilters
        val route = this@VideoFeedRoute
        if (route == Hanime || route == Pornhub) {
            int(filters.minDurationMinutes ?: 0)
            int(filters.maxDurationMinutes ?: 0)
        }
        if (route == Hanime || route == Iwara) {
            int(filters.year ?: 0)
            int(filters.month ?: 0)
        }
        if (route == Hanime || route == R34v || route == Iwara) strings(filters.includeTags)
        if (route == Hanime) {
            text(filters.brand.orEmpty())
            text(filters.category.orEmpty())
        }
    }
}
