package com.raven.app.sites.audio

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioListingFiltersTest {
    @Test fun subtitleScoreAndDistinctPerformersRequireMetadata() {
        fun card(fields: String) = requireNotNull(Asmr100WorkParsers.workItemFromJson(
            Json.parseToJsonElement("""{"id":123,"title":"Test"$fields}""").jsonObject,
        ))
        val item = card(""","has_subtitle":true,"rate_average_2dp":4.5,"vas":[{"name":"A"},{"name":"A"}]""")
        assertEquals("带字幕", item.extra["filter.字幕"])
        assertEquals("4.5 分及以上", item.extra["filter.评分"])
        assertEquals("单人", item.extra["filter.声优"])
        assertTrue(card("").extra.none { it.key.startsWith("filter.") })
    }
}
