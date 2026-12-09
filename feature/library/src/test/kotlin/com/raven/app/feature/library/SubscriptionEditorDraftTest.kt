package com.raven.app.feature.library

import androidx.compose.runtime.mutableStateOf
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagSubscription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionEditorDraftTest {

    private fun subscription(siteId: SiteId) = TagSubscription(
        siteId = siteId,
        slug = "example",
        label = "Example",
        url = "https://${siteId.value}.example/tag/example",
    )

    private fun existingGroup(sites: List<SiteId>) = SubscriptionGroup(
        key = "tag:example",
        slug = "example",
        label = "Example",
        scope = SearchScope.TAG,
        coverage = SubscriptionCoverage.MULTI,
        subscriptions = sites.map(::subscription),
        siteCount = sites.size,
        unreadCount = 0,
    )

    @Test
    fun `new draft edits its slug and truncates labels to eighty characters`() {
        val draft = SubscriptionEditorDraft(null, mutableStateOf(""), mutableStateOf(""))

        draft.updateSlug("tag:new")
        draft.updateLabel("标".repeat(100))

        assertEquals("tag:new", draft.slug)
        assertEquals(80, draft.label.length)
        assertEquals(SubscriptionCoverage.SINGLE, draft.coverage)
        assertTrue(draft.selectedSiteIds.isEmpty())
    }

    @Test
    fun `existing draft keeps its slug while the label stays editable`() {
        val draft = SubscriptionEditorDraft(
            existingGroup(listOf(SiteId.NHENTAI)),
            mutableStateOf("example"),
            mutableStateOf("Example"),
        )

        draft.updateSlug("changed")
        draft.updateLabel("Renamed")

        assertEquals("example", draft.slug)
        assertEquals("Renamed", draft.label)
        assertEquals(setOf(SiteId.NHENTAI), draft.selectedSiteIds)
    }

    @Test
    fun `switching coverage to single collapses a multi-site selection`() {
        val draft = SubscriptionEditorDraft(null, mutableStateOf("tag:x"), mutableStateOf(""))
        draft.selectCoverage(SubscriptionCoverage.MULTI)
        draft.toggleSite(SiteId.NHENTAI)
        draft.toggleSite(SiteId.R34V)
        assertEquals(2, draft.selectedSiteIds.size)

        draft.selectCoverage(SubscriptionCoverage.SINGLE)
        assertEquals(1, draft.selectedSiteIds.size)

        draft.toggleSite(SiteId.EVERIA)
        assertEquals(setOf(SiteId.EVERIA), draft.selectedSiteIds)
    }

    @Test
    fun `all coverage ignores per-site toggles and only needs an eligible catalogue`() {
        val draft = SubscriptionEditorDraft(null, mutableStateOf("tag:x"), mutableStateOf(""))
        draft.selectCoverage(SubscriptionCoverage.ALL)
        draft.toggleSite(SiteId.NHENTAI)

        assertTrue(draft.selectedSiteIds.isEmpty())
        assertFalse(draft.canSave(hasEligibleSites = false))
        assertTrue(draft.canSave(hasEligibleSites = true))
    }

    @Test
    fun `multi coverage requires two selected sites and a non-blank slug`() {
        val draft = SubscriptionEditorDraft(null, mutableStateOf("tag:multi"), mutableStateOf(""))
        draft.selectCoverage(SubscriptionCoverage.MULTI)
        draft.toggleSite(SiteId.NHENTAI)
        assertFalse(draft.canSave(hasEligibleSites = true))

        draft.toggleSite(SiteId.R34V)
        assertTrue(draft.canSave(hasEligibleSites = true))

        draft.toggleSite(SiteId.R34V)
        assertFalse(draft.canSave(hasEligibleSites = true))
    }
}
