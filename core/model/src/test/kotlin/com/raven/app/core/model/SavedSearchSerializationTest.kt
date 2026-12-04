package com.raven.app.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedSearchSerializationTest {
    @Test
    fun `only checked single-site legacy searches infer a baseline`() {
        val payload = Json.decodeFromString<RavenBackupPayload>(
            """
            {
              "schemaVersion": 1,
              "exportedAt": 100,
              "savedSearches": [
                {"id":"one","name":"One","siteIds":["iwara"],"lastCheckedAt":99},
                {"id":"many","name":"Many","siteIds":["iwara","nhentai"],"lastCheckedAt":99},
                {"id":"new","name":"New","siteIds":["iwara"]},
                {"id":"reset","name":"Reset","siteIds":["iwara"],"lastCheckedAt":99,"baselinedSiteIds":[]}
              ]
            }
            """.trimIndent(),
        )

        assertEquals(
            listOf(listOf(SiteId.IWARA), emptyList(), emptyList(), emptyList()),
            payload.savedSearches.map(SavedSearch::baselinedSiteIds),
        )
    }
}
