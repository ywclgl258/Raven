package com.raven.app.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnimekoLinkTest {
    @Test
    fun onlyPositiveBangumiIdsCanOpenSubjects() {
        assertEquals("ani://subjects/123", animekoSubjectLink("123"))
        listOf(null, "", "0", "-1", "1?ep=3", "1/episodes", "999999999999").forEach {
            assertNull(animekoSubjectLink(it))
        }
    }
}
