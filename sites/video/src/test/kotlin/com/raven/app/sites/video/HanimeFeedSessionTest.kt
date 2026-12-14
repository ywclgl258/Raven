package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HanimeFeedSessionTest {
    @Test
    fun privatePagesPinEpochBeforeUidLookupAndKeepItOnRetry() = runTest {
        val site = SiteId.HANIME1
        val sessions = InMemorySiteSessionStore()
        val store = object : SiteSessionStore by sessions {
            override fun getSecret(siteId: SiteId, key: String): String? {
                val uid = sessions.getSecret(siteId, key)
                sessions.saveSecret(siteId, key, "222")
                return uid
            }
        }
        for ((section, path) in mapOf("my_likes" to "likes", "my_saves" to "saves", "my_subscriptions" to "SL")) {
            HanimeSitePlugin.persistAccountUserId(sessions, "111")
            val epoch = sessions.authEpoch(site)
            var attempt = 0
            val http = FakeHttpClientAdapter { SiteHttpResponse(if (++attempt == 1) 429 else 200, it.url) }
            val plugin = HanimeSitePlugin(http, store, rateLimitBackoffMs = 0)
            plugin.feedSource.loadFeed(FeedRequest(site, section = section, page = 2))
            assertEquals(2, http.requests.size)
            for (request in http.requests) {
                assertEquals("${plugin.descriptor.baseUrl.trimEnd('/')}/user/111/$path?page=2", request.url)
                assertEquals(epoch, request.authEpoch)
                assertFalse(request.allowCache)
            }
        }
    }
}
