package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** The target comes from the loaded page. A write never falls back to a mirror or repeats a POST. */
fun copyCommentInteractions(
    site: SiteId,
    http: HttpClientAdapter,
    store: SiteSessionStore?,
    origin: String,
    hosts: suspend () -> List<String>,
    headers: (String) -> Map<String, String>,
    replies: WorkReplySource,
    options: CommentOptions = CommentOptions(minLength = 3, maxLength = 200, localLikes = true),
): CommentInteractions = CommentInteractions(
    work = setOf(CommentAction.POST, CommentAction.REPLY),
    chapter = if (site == CopyCommentFeed.CHAPTER.owner) setOf(CommentAction.POST) else emptySet(),
    options = options,
    replies = replies,
) { command ->
    val token = store?.getBearerToken(site)?.takeIf(String::isNotBlank)
        ?: throw SiteException.AuthRequired(siteId = site)
    val feed = requireNotNull(CopyCommentFeed.forCommand(site, command))
    val body = feed.postBody(command)
    val host = hosts().firstOrNull { CopyAppProtocol.isPinnedApiHost(it) }
        ?: throw SiteException.Network("暂无可用评论节点", site)
    // Initialising the stable device identity can advance the session epoch.
    val requestHeaders = headers(token) + mapOf("Origin" to origin, "Referer" to "$origin/")
    val epoch = store.authEpoch(site)
    if (store.getBearerToken(site) != token) throw SiteException.Cancelled(siteId = site)
    val request = SiteHttpRequest(
        url = feed.postUrl(host), siteId = site, method = SiteHttpMethod.POST, kind = SiteRequestKind.API,
        headers = requestHeaders, body = body.encodeToByteArray(), contentType = "application/x-www-form-urlencoded",
        followRedirects = false, allowCookies = false, allowCache = false, allowRetry = false, authEpoch = epoch,
    )
    val response = http.execute(request)
    if (store.authEpoch(site) != epoch) throw SiteException.Cancelled(siteId = site)
    if (response.finalUrl != request.url) throw SiteException.ParseError("评论请求发生跳转", site)
    response.requireCommentSuccess(site)
}

private fun SiteHttpResponse.requireCommentSuccess(site: SiteId) {
    val status = if (isSuccessful) {
        val root = suspendRunCatching { Json.parseToJsonElement(bodyText()) as? JsonObject }.getOrNull()
        root?.safeInt("code") ?: throw SiteException.ParseError("未收到评论确认", site)
    } else code
    if (status == 429) throw SiteException.RateLimited(retryAfterSeconds, siteId = site)
    CopyAppProtocol.parseApiErrorOrNull(status, "", site)?.let { throw it }
}
