package com.raven.app

import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class VideoLookupContractTest {
    @Test
    fun authorizedLookupRoundTripPreservesResultsAndPausedPlayerContext() {
        val parent = RavenRoute.VideoDetail(
            SiteId.HANIME1.value, "42", "/watch?v=42", "作品", "cover",
            offlineOnly = true, queueToken = "queue", positionMs = 12_345L,
        )
        val results = listOf(
            RavenRoute.SiteFeed(parent.siteId, query = "tag", scope = "TAG"),
            RavenRoute.SiteFeed(parent.siteId, query = "author", scope = "AUTHOR"),
            RavenRoute.SiteDirectory(parent.siteId, "tags"),
            RavenRoute.Search(initialQuery = "other work", crossSite = true, sourceSiteId = parent.siteId),
        )
        for (target in results) {
            val request = RavenRoute.VideoLookup(parent, target)
            val restored = MainActivityIntentContract.parseAuthorizedNavigateRoute(
                MainActivityIntentContract.encodeRoute(request), MainActivityIntentContract.internalTokenForTest(),
            ) as RavenRoute.VideoLookup
            assertEquals(request, restored)
            assertEquals(target, restored.results)
            val args = restored.detail.toPausedPlayerArgs()
            assertEquals(SiteId.HANIME1, args.siteId)
            assertEquals(parent.mediaId, args.mediaId)
            assertEquals(parent.queueToken, args.queueToken)
            assertEquals(parent.positionMs, args.startPositionMs)
            assertEquals(parent.offlineOnly, args.offlineOnly)
            assertFalse(args.autoplay)
        }
    }
}
