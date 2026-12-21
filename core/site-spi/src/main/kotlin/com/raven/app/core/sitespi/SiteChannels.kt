package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteSectionSpec

/** Sections the site's feed source can open directly. */
fun SitePlugin.feedSections(): List<SiteSectionSpec> =
    if (feedSource == null) emptyList() else descriptor.sections.filterNot { it.isDirectory }

/** Source-specific definitions take precedence over descriptor defaults with the same ID. */
fun SitePlugin.directorySections(): List<SiteSectionSpec> {
    val source = directorySource ?: return emptyList()
    return (source.directorySections() + descriptor.sections.filter { it.isDirectory })
        .distinctBy { it.id }
}

/** Picks a few destinations for Home and leaves the complete list available in the site catalogue. */
fun SitePlugin.featuredSections(): List<SiteSectionSpec> {
    val feeds = feedSections()
    val directories = directorySections()
    RustParsers.request(14, {
        strings(feeds.map { it.id })
        strings(directories.map { it.id })
        strings(descriptor.featuredSectionIds)
    }) {
        val all = feeds + directories
        indices(all.size).map(all::get)
    }?.let { return it }
    return buildList {
        val byId = (directories + feeds).associateBy { it.id }
        addAll(descriptor.featuredSectionIds.mapNotNull(byId::get))
        feeds.firstOrNull()?.let(::add)
        directories.firstOrNull()?.let(::add)
        addAll(feeds)
        addAll(directories)
    }.distinctBy { it.id to it.isDirectory }.take(5)
}
