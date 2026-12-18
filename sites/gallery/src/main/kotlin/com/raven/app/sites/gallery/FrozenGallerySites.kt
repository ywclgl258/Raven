package com.raven.app.sites.gallery

import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SitePlugin

/**
 * Retired gallery sites whose last implementation still ships inside the site base package.
 *
 * A frozen plugin keeps rendering existing favourites, downloads and cached media. What a frozen
 * site may do is decided by the host: it is never listed as an active site and never browsed, so
 * only record-scoped lookups ([com.raven.app.core.sitespi.SiteRegistry.record]) can reach it.
 */
fun frozenGallerySitePlugins(http: HttpClientAdapter): List<SitePlugin> = listOf(CosersloveSitePlugin(http))
