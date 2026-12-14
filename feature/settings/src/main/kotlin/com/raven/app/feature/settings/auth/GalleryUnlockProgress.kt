package com.raven.app.feature.settings.auth

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.core.sitespi.UnlockedGallery

/** One visible attempt. Late callbacks cannot publish a cancelled or partially read album. */
internal class GalleryUnlockProgress {
    enum class Step { CHALLENGE, INVALID_PAGINATION, EXPAND, WAIT, NEXT, COMPLETE, CLOSED }

    private val collected = linkedMapOf<String, String?>()
    private var state = Step.WAIT
    var page = 1
        private set
    var pages = 1
        private set

    fun discover(challenge: Boolean, lastPage: Int): Step {
        if (state == Step.CLOSED || state == Step.COMPLETE) return Step.WAIT
        if (challenge) return Step.CHALLENGE.also { state = it }
        if (lastPage < 1) {
            close()
            return Step.INVALID_PAGINATION
        }
        if (state == Step.EXPAND) return Step.WAIT
        if (page == 1) pages = lastPage
        state = Step.EXPAND
        return state
    }

    fun accept(urls: Map<String, String?>, stable: Boolean, pending: Boolean): Step {
        if (state != Step.EXPAND || !canCommitUnlockPage(collected.keys, urls.keys, stable, pending)) return Step.WAIT
        collected.putAll(urls)
        state = if (page == pages) Step.COMPLETE else Step.NEXT
        if (state == Step.NEXT) page++
        return state
    }

    fun publish(site: SiteId, album: String, title: String): Boolean {
        if (state != Step.COMPLETE) return false
        GalleryUnlockCache.put(UnlockedGallery(site, album, title, collected.keys.toList(), collected.values.toList()))
        close()
        return true
    }

    fun close() {
        state = Step.CLOSED
        collected.clear()
    }
}
