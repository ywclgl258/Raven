package com.raven.app.sites.gallery

import org.junit.Assert.assertEquals
import org.junit.Test

class GallerySrcsetTest {
    @Test
    fun compactCandidatesKeepCommasInsideUrls() {
        assertEquals(
            listOf(
                GallerySrcset.Candidate("data:image/png;base64,AAAA", "1x"),
                GallerySrcset.Candidate("/photos/one,two.webp?crop=100,200", "2x"),
                GallerySrcset.Candidate("relative.webp", "3x"),
            ),
            GallerySrcset.candidates(
                "data:image/png;base64,AAAA 1x,/photos/one,two.webp?crop=100,200 2x,relative.webp 3x",
            ).toList(),
        )
    }

    @Test
    fun descriptorlessCandidateRecognizesATrailingSeparator() {
        val candidates = GallerySrcset.candidates("first.webp, second.webp 2x").toList()
        assertEquals(
            listOf(GallerySrcset.Candidate("first.webp"), GallerySrcset.Candidate("second.webp", "2x")),
            candidates,
        )
    }
}
