package com.raven.app.sites.video

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountOutcome
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoAccountWritersTest {
    @Test
    fun r34vWriterValidatesTargetsAndTogglesFavouriteWithVerification() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val writer = r34vWriter(http, store)
        val item = MediaItem(
            siteId = SiteId.R34V,
            id = "12345",
            url = "${R34vSitePlugin.BASE_URL}/video/12345/demo/",
            kind = MediaKind.VIDEO,
            title = "Demo",
        )
        assertTrue(writer.accepts(item))
        assertFalse(writer.accepts(item.copy(url = "${R34vSitePlugin.BASE_URL}/video/12345/../bad/")))
        assertFalse(writer.accepts(item.copy(kind = MediaKind.COMIC)))

        store.saveUsername(SiteId.R34V, "alice")
        store.replaceCookies(SiteId.R34V, mapOf("PHPSESSID" to "sess-1"))
        val missingLogout = runCatching {
            http.onGet(item.url, body = "<html>no logout</html>")
            writer.open(item) { true }
        }.exceptionOrNull()
        assertTrue(missingLogout is SiteException.ParseError)

        var saved = false
        http.onGetDynamic(item.url) { req ->
            val addClass = if (saved) "hidden" else ""
            val delClass = if (saved) "" else "hidden"
            val html = """
                <html>
                  <a href="/logout/">Logout</a>
                  <div id="add_fav_0" class="$addClass">
                    <a data-video-id="12345" data-fav-type="0">Add</a>
                  </div>
                  <div id="delete_fav_0" class="$delClass">
                    <a data-video-id="12345" data-fav-type="0">Delete</a>
                  </div>
                </html>
            """.trimIndent()
            SiteHttpResponse(200, req.url, body = html.toByteArray())
        }
        http.onPost(item.url) { req ->
            val body = String(req.body ?: ByteArray(0), Charsets.UTF_8)
            assertTrue(body.contains("action=add_to_favourites"))
            saved = true
            SiteHttpResponse(200, req.url, body = """{"status":"success"}""".toByteArray())
        }
        val review = writer.open(item) { true }
        assertEquals("alice", review.username)
        assertEquals(listOf("收藏"), review.choices)
        assertEquals(AccountOutcome.VERIFIED, review.confirm(0))
    }

    @Test
    fun hanimeWriterValidatesTargetsAndVerifiesWatchLaterAndLikeMutations() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val writer = hanimeWriter(http, store)
        val item = MediaItem(
            siteId = SiteId.HANIME1,
            id = "4242",
            url = "${HanimeSitePlugin.BASE_URL}/watch?v=4242",
            kind = MediaKind.VIDEO,
            title = "Demo",
        )
        assertTrue(writer.accepts(item))
        assertFalse(writer.accepts(item.copy(id = "abc")))
        assertFalse(writer.accepts(item.copy(url = "${HanimeSitePlugin.BASE_URL}/watch?v=9999")))

        store.saveCookies(SiteId.HANIME1, mapOf("hanime1_session" to "s1"))
        val missingUid = runCatching { writer.open(item) { true } }.exceptionOrNull()
        assertTrue(missingUid is SiteException.ParseError)

        store.saveSecret(SiteId.HANIME1, HanimeAuthProvider.HANIME_USER_ID_KEY, "77")
        var laterSaved = false
        var liked = false
        http.onGetDynamic(item.url) { req ->
            val html = """
                <html>
                  <head><meta name="csrf-token" content="tok123" /></head>
                  <body>
                    <a id="user-modal-trigger" href="${HanimeSitePlugin.BASE_URL}/user/77">me</a>
                    <form id="video-save-form" action="/save">
                      <input class="playlist-checkbox" id="save" type="checkbox" ${if (laterSaved) "checked" else ""} />
                      <input id="playlist-user-id" value="77" />
                      <input id="playlist-video-id" value="4242" />
                    </form>
                    <form action="/like">
                      <input name="like-foreign-id" value="4242" />
                      <input name="like-user-id" value="77" />
                      <input name="like-status" value="${if (liked) "1" else "0"}" />
                      <input name="unlike-status" value="0" />
                      <input name="likes-count" value="10" />
                      <input name="unlikes-count" value="1" />
                    </form>
                  </body>
                </html>
            """.trimIndent()
            SiteHttpResponse(200, req.url, body = html.toByteArray())
        }
        http.onPost("${HanimeSitePlugin.BASE_URL}/save") {
            laterSaved = true
            SiteHttpResponse(200, it.url, body = """{"success":true,"status":"ok","message":"saved"}""".toByteArray())
        }
        http.onPost("${HanimeSitePlugin.BASE_URL}/like") {
            liked = true
            SiteHttpResponse(200, it.url, body = """{"ok":true}""".toByteArray())
        }

        val laterReview = writer.open(item) { true }
        assertEquals(listOf("加入稍后再看", "喜欢"), laterReview.choices)
        assertEquals(AccountOutcome.VERIFIED, laterReview.confirm(0))

        val likeReview = writer.open(item) { true }
        assertEquals(listOf("移出稍后再看", "喜欢"), likeReview.choices)
        assertEquals(AccountOutcome.VERIFIED, likeReview.confirm(1))
    }
}
