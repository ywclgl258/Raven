package com.raven.app

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.AccountOutcome
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.sites.audio.Asmr100SitePlugin
import com.raven.app.sites.comic.EhentaiSitePlugin
import com.raven.app.sites.comic.ExhentaiSitePlugin
import com.raven.app.sites.comic.MangacopySitePlugin
import com.raven.app.sites.comic.RelamanhuaSitePlugin
import com.raven.app.sites.novel.CopynovelSitePlugin
import com.raven.app.sites.video.HanimeSitePlugin
import com.raven.app.sites.video.IwaraSitePlugin
import com.raven.app.sites.video.R34vSitePlugin
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountWriteContractTest {
    private val store = InMemorySiteSessionStore()
    private var read: (String) -> String = { error("Unexpected GET") }
    private var submit: (SiteHttpRequest, String) -> String = { _, _ -> error("Unexpected mutation") }
    private val requests = mutableListOf<SiteHttpRequest>()
    private val http = object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            assertFalse(request.allowCache || request.allowRetry || request.followRedirects)
            assertEquals(store.authEpoch(requireNotNull(request.siteId)), request.authEpoch)
            val body = if (request.method == SiteHttpMethod.GET) read(request.url)
                else submit(request, request.body?.decodeToString().orEmpty())
            return SiteHttpResponse(200, request.url, body = body.encodeToByteArray())
        }
    }

    private suspend fun SitePlugin.applyOnce(item: MediaItem, title: String, method: SiteHttpMethod = SiteHttpMethod.POST) {
        requests.clear()
        val writer = requireNotNull(accountWriter)
        assertFalse(writer.accepts(item.copy(url = "https://example.org/other")))
        val review = writer.open(item) { true }
        val reads = requests.size
        assertTrue(reads > 0 && requests.all { it.method == SiteHttpMethod.GET })
        val index = review.choices.indexOf(title)
        assertTrue("Missing $title on $id", index >= 0)
        assertEquals(AccountOutcome.VERIFIED, review.confirm(index))
        assertEquals(AccountOutcome.CHANGED, review.confirm(index))
        assertEquals(reads * 3 + 1, requests.size)
        assertEquals(method, requests[reads * 2].method)
        assertEquals(1, requests.count { it.method != SiteHttpMethod.GET })
        assertTrue(requests.all { it.siteId == id })
    }

    @Test fun threeShelvesUseNativeWorkIdsAndTheirOwnPinnedHosts() = runTest {
        val cases = listOf(
            Triple(MangacopySitePlugin(http, store), "https://www.mangacopy.com/comic", "api.copy202601.com"),
            Triple(CopynovelSitePlugin(http, store), "https://www.mangacopy.com/book", "api.copy202601.com"),
            Triple(RelamanhuaSitePlugin(http, store), "https://m.relamanhua.org/v2h5/details/comic", "mapi.hotmangasg.com"),
        )
        for ((plugin, prefix, host) in cases) {
            val resource = if (plugin is CopynovelSitePlugin) "book" else "comic"
            val item = MediaItem(plugin.id, "series", "$prefix/series", plugin.descriptor.primaryKind, "Series")
            store.saveBearerToken(plugin.id, "fixture", "reader")
            CopyAppProtocol.stableDeviceIdentity(store, plugin.id)
            var saved = false
            read = { url ->
                assertTrue(url.startsWith("https://$host/api/v3/"))
                val data = if ("/query?" in url) """{"collect":${if (saved) "43" else "null"},"is_login":true}"""
                else """{"$resource":{"path_word":"series","uuid":"native"}}"""
                """{"code":200,"results":$data}"""
            }
            submit = { req, body ->
                assertEquals("https://$host/api/v3/member/collect/$resource", req.url)
                assertTrue("Token fixture" in req.headers.values)
                assertEquals("${resource}_id=native&is_collect=${if (saved) 0 else 1}", body)
                saved = !saved
                """{"code":200}"""
            }
            plugin.applyOnce(item, "加入书架")
            plugin.applyOnce(item, "移出书架")
            assertFalse(saved)
            assertFalse(requireNotNull(plugin.accountWriter).accepts(item.copy(id = "series:chapter")))
        }
    }

    @Test fun missingAccountFlagsAndMismatchedTargetsNeverOfferAChange() = runTest {
        val cases = listOf(
            MangacopySitePlugin(http, store) to "https://www.mangacopy.com/comic/series",
            RelamanhuaSitePlugin(http, store) to "https://m.relamanhua.org/v2h5/details/comic/series",
        )
        for ((plugin, url) in cases) {
            val item = MediaItem(plugin.id, "series", url, MediaKind.SERIAL_COMIC, "Series")
            store.saveBearerToken(plugin.id, "fixture", "reader")
            CopyAppProtocol.stableDeviceIdentity(store, plugin.id)
            val writer = requireNotNull(plugin.accountWriter)
            for ((slug, query) in listOf(
                "series" to """{"is_login":true}""",
                "series" to """{"is_login":false,"collect":null}""",
                "series" to """{"is_login":true,"collect":{}}""",
                "other" to """{"is_login":true,"collect":null}""",
            )) {
                read = { requestUrl ->
                    val data = if ("/query?" in requestUrl) query else """{"comic":{"path_word":"$slug","uuid":"native"}}"""
                    """{"code":200,"results":$data}"""
                }
                assertTrue(runCatching { writer.open(item) { true } }.exceptionOrNull() is SiteException.ParseError)
            }
        }
        assertTrue(requests.all { it.method == SiteHttpMethod.GET })
    }

    @Test fun deniedExAccessKeepsTheSharedIdentityAndNeverFallsBackToEh() = runTest {
        val forbidden = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                assertTrue(request.url.startsWith("https://exhentai.org/"))
                assertEquals(SiteHttpMethod.GET, request.method)
                requests += request
                return SiteHttpResponse(401, request.url)
            }
        }
        val eh = EhentaiSitePlugin(forbidden, store)
        val ex = ExhentaiSitePlugin(forbidden, store)
        store.saveCookies(eh.id, mapOf("ipb_member_id" to "77", "ipb_pass_hash" to "a".repeat(32)))
        val item = MediaItem(ex.id, "7", "https://exhentai.org/g/7/abcdef/", MediaKind.COMIC, "Work")
        val result = runCatching { ex.accountWriter.open(item) { true } }
        assertTrue(result.exceptionOrNull() is SiteException.Network)
        assertTrue(eh.authProvider.currentAuthState().isAuthenticated)
        assertEquals(1, requests.size)
    }

    @Test fun iwaraFollowAndLikeAreIndependentOnImagesAndVideos() = runTest {
        val plugin = IwaraSitePlugin(http, store)
        store.saveBearerToken(plugin.id, "fixture")
        for ((kind, path) in mapOf(MediaKind.VIDEO to "video", MediaKind.PHOTO to "image")) {
            var liked = false
            var following = false
            val item = MediaItem(plugin.id, "7", "https://www.iwara.tv/$path/7", kind, "Work")
            read = { url ->
                if (url.endsWith("/user")) """{"user":{"id":"me"}}"""
                else """{"id":"7","liked":$liked,"user":{"id":"42","name":"Artist","following":$following}}"""
            }
            submit = { req, _ ->
                assertEquals("Bearer fixture", req.headers["Authorization"])
                val set = req.method == SiteHttpMethod.POST
                when (req.url) {
                    "https://apiq.iwara.tv/user/42/followers" -> following = set
                    "https://apiq.iwara.tv/$path/7/like" -> liked = set
                    else -> error("Wrong subject")
                }
                "{}"
            }
            plugin.applyOnce(item, "关注 Artist")
            plugin.applyOnce(item, "喜欢作品")
            plugin.applyOnce(item, "取消关注 Artist", SiteHttpMethod.DELETE)
            assertTrue(liked && !following)
            plugin.applyOnce(item, "取消喜欢作品", SiteHttpMethod.DELETE)
        }
    }

    @Test fun listeningUsesNumericIdAndDoesNotRemoveRatingOrReview() = runTest {
        val plugin = Asmr100SitePlugin(http, store)
        store.saveBearerToken(plugin.id, "fixture", "reader")
        val item = MediaItem(plugin.id, "BJ123456", "https://www.asmr-100.com/work/BJ123456", MediaKind.AUDIO, "Work",
            extra = mapOf("apiId" to "456"))
        var progress = "null"
        read = { url ->
            if (url.endsWith("/api/auth/me")) """{"user":{"name":"reader"}}"""
            else """{"id":456,"title":"Work","source_id":"BJ123456","progress":$progress,"userRating":4,"review_text":"keep"}"""
        }
        for ((target, name) in mapOf("listening" to "在听", "listened" to "听完", "replay" to "重听", "marked" to "想听", "postponed" to "搁置")) {
            submit = { req, body ->
                assertEquals("https://api.asmr-200.com/api/review?progressOnly=true", req.url)
                assertEquals("""{"work_id":456,"progress":"$target","rating":4,"review_text":"keep"}""", body)
                progress = """"$target""""
                "{}"
            }
            plugin.applyOnce(item, "设为$name", SiteHttpMethod.PUT)
        }
    }

    @Test fun galleryGroupChangesKeepTheNoteOnTheSelectedHost() = runTest {
        for (plugin in listOf(EhentaiSitePlugin(http, store), ExhentaiSitePlugin(http, store))) {
            val host = "https://${plugin.descriptor.defaultHost}"
            val item = MediaItem(plugin.id, "7", "$host/g/7/abcdef/", MediaKind.COMIC, "Work")
            store.saveCookies(plugin.id, mapOf("ipb_member_id" to "77", "ipb_pass_hash" to "a".repeat(32)))
            var group = "favdel"
            val popup = "$host/gallerypopups.php?gid=7&t=abcdef&act=addfav"
            read = { url ->
                assertEquals(popup, url)
                val saved = group != "favdel"
                val rows = listOf("0", "1", "favdel").filter { saved || it != "favdel" }.joinToString("") {
                    """<input type=radio name=favcat value="$it" ${if (group == it) "checked" else ""}>"""
                }
                val label = if (saved) "Apply Changes" else "Add to Favorites"
                """<form>$rows<textarea name=favnote>keep&amp;me</textarea><input name=submit value="$label"></form>"""
            }
            submit = { req, body ->
                assertEquals(popup, req.url)
                assertTrue(req.allowCookies && "favnote=keep%26me" in body)
                group = body.substringAfter("favcat=").substringBefore('&')
                "ok"
            }
            plugin.applyOnce(item, "收藏到「分组 1」")
            plugin.applyOnce(item, "移至「分组 2」")
            plugin.applyOnce(item, "移出原站收藏")
        }
    }

    @Test fun rule34UsesTheSameCsrfCookieAndFormValue() = runTest {
        val plugin = R34vSitePlugin(http, store)
        val item = MediaItem(plugin.id, "7", "https://rule34video.com/video/7/work/", MediaKind.VIDEO, "Work")
        store.saveCookies(plugin.id, mapOf("PHPSESSID" to "fixture"))
        store.saveUsername(plugin.id, "reader")
        var saved = false
        read = {
            "<a href='/logout/'>out</a>" + listOf("add", "delete").joinToString("") {
                val hide = if ((it == "add") == saved) "hidden" else ""
                """<li id="${it}_fav_0" class="$hide"><a data-video-id="7" data-fav-type="0"></a></li>"""
            }
        }
        submit = { req, body ->
            assertEquals(item.url, req.url)
            val csrf = body.substringAfter("csrf_token=").substringBefore('&')
            assertTrue(csrf.isNotEmpty() && "csrf_token=$csrf" in req.headers.getValue("Cookie"))
            assertTrue("action=" + (if (saved) "delete_from_favourites" else "add_to_favourites") in body)
            saved = !saved
            """{"status":"success"}"""
        }
        plugin.applyOnce(item, "收藏")
        plugin.applyOnce(item, "取消收藏")
    }

    @Test fun hanimeChecksUidVideoAndFreshCsrfBeforeBothChanges() = runTest {
        val plugin = HanimeSitePlugin(http, store)
        val item = MediaItem(plugin.id, "7", "https://hanime1.me/watch?v=7", MediaKind.VIDEO, "Work")
        store.saveCookies(plugin.id, mapOf("session" to "fixture"))
        store.saveSecret(plugin.id, "hanime_user_id", "42")
        var uid = "42"
        var saved = false
        var liked = false
        var serial = 0
        read = {
            """<meta name=csrf-token content="nonce${++serial}"><a id=user-modal-trigger href="/user/$uid"></a>
                <form id=video-save-form action="/save"><input id=playlist-user-id value="$uid"><input id=playlist-video-id value=7>
                <input id=save class=playlist-checkbox type=checkbox ${if (saved) "checked" else ""}></form>
                <form action="/like"><input name=like-foreign-id value=7><input name=like-user-id value="$uid">
                <input name=like-status value="${if (liked) "1" else ""}"><input name=unlike-status value="">
                <input name=likes-count value=10><input name=unlikes-count value=2></form>"""
        }
        submit = { req, body ->
            assertEquals("nonce$serial", req.headers["X-CSRF-TOKEN"])
            assertTrue("_token=nonce$serial" in body)
            if (req.url.endsWith("/save")) {
                assertTrue("input_id=save" in body && "is_checked=${!saved}" in body)
                saved = !saved
            } else {
                assertEquals("https://hanime1.me/like", req.url)
                assertTrue("like-is-positive=1" in body)
                liked = !liked
            }
            "{}"
        }
        plugin.applyOnce(item, "加入稍后再看")
        plugin.applyOnce(item, "喜欢")
        plugin.applyOnce(item, "移出稍后再看")
        plugin.applyOnce(item, "取消喜欢")
        val review = requireNotNull(plugin.accountWriter).open(item) { true }
        uid = "43"
        assertTrue(runCatching { review.confirm(0) }.exceptionOrNull() is SiteException.ParseError)
        assertFalse(saved || liked)
    }

    @Test fun hanimeRejectsFailurePayloadsEvenWhenExternalClientMatchesTarget() = runTest {
        val plugin = HanimeSitePlugin(http, store)
        val item = MediaItem(plugin.id, "7", "https://hanime1.me/watch?v=7", MediaKind.VIDEO, "Work")
        store.saveCookies(plugin.id, mapOf("session" to "fixture"))
        store.saveSecret(plugin.id, "hanime_user_id", "42")
        var saved = false
        var liked = false
        var serial = 0
        read = {
            """<meta name=csrf-token content="nonce${++serial}"><a id=user-modal-trigger href="/user/42"></a>
                <form id=video-save-form action="/save"><input id=playlist-user-id value=42><input id=playlist-video-id value=7>
                <input id=save class=playlist-checkbox type=checkbox ${if (saved) "checked" else ""}></form>
                <form action="/like"><input name=like-foreign-id value=7><input name=like-user-id value=42>
                <input name=like-status value="${if (liked) "1" else ""}"><input name=unlike-status value="">
                <input name=likes-count value=10><input name=unlikes-count value=2></form>"""
        }
        val writer = requireNotNull(plugin.accountWriter)
        suspend fun confirmAction(label: String, responseBody: String, flipOnSubmit: Boolean): AccountOutcome {
            requests.clear()
            val review = writer.open(item) { true }
            val index = review.choices.indexOf(label)
            assertTrue("Missing $label", index >= 0)
            submit = { req, _ ->
                if (flipOnSubmit) {
                    if (req.url.endsWith("/save")) saved = !saved else liked = !liked
                }
                responseBody
            }
            val outcome = review.confirm(index)
            assertEquals(1, requests.count { it.method != SiteHttpMethod.GET })
            assertEquals(AccountOutcome.CHANGED, review.confirm(index))
            assertEquals(1, requests.count { it.method != SiteHttpMethod.GET })
            return outcome
        }

        // Reject explicit failures, conflicting fields, unknown schemas, login HTML, and malformed JSON even if readback matches.
        for (payload in listOf(
            """{"success":false}""",
            """{"success":true,"status":"error"}""",
            """{"unexpected":"value"}""",
            """{"message":"ok"}""",
            """<html>login</html>""",
            """{broken""",
        )) {
            saved = false
            assertEquals("save rejected for $payload", AccountOutcome.UNVERIFIED, confirmAction("加入稍后再看", payload, flipOnSubmit = true))
            assertEquals("unsave rejected for $payload", AccountOutcome.UNVERIFIED, confirmAction("移出稍后再看", payload, flipOnSubmit = true))
            liked = false
            assertEquals("like rejected for $payload", AccountOutcome.UNVERIFIED, confirmAction("喜欢", payload, flipOnSubmit = true))
            assertEquals("unlike rejected for $payload", AccountOutcome.UNVERIFIED, confirmAction("取消喜欢", payload, flipOnSubmit = true))
        }

        // Contradictory readback after accepted submit -> UNVERIFIED
        saved = false
        liked = false
        assertEquals(AccountOutcome.UNVERIFIED, confirmAction("加入稍后再看", """{"success":true}""", flipOnSubmit = false))
        assertEquals(AccountOutcome.UNVERIFIED, confirmAction("喜欢", """{"status":"ok"}""", flipOnSubmit = false))

        // Post-submit timeout -> UNVERIFIED, 1 write
        requests.clear()
        val timeoutReview = writer.open(item) { true }
        submit = { _, _ -> throw IOException("timeout") }
        assertEquals(AccountOutcome.UNVERIFIED, timeoutReview.confirm(0))
        assertEquals(1, requests.count { it.method != SiteHttpMethod.GET })

        // Already at target before submit -> ALREADY_SET, 0 writes
        requests.clear()
        val alreadyReview = writer.open(item) { true }
        saved = true
        assertEquals(AccountOutcome.ALREADY_SET, alreadyReview.confirm(0))
        assertEquals(0, requests.count { it.method != SiteHttpMethod.GET })

        // Account change / incognito / revoked permission before send -> Cancelled, 0 writes
        requests.clear()
        var permitted = true
        val gatedReview = writer.open(item) { permitted }
        permitted = false
        assertTrue(runCatching { gatedReview.confirm(0) }.exceptionOrNull() is SiteException.Cancelled)
        assertEquals(0, requests.count { it.method != SiteHttpMethod.GET })
    }
}
