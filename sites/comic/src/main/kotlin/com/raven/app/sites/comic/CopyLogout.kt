package com.raven.app.sites.comic

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.HttpClientAdapter

internal suspend fun HttpClientAdapter.logoutCopyAccount(
    siteId: SiteId,
    apiHosts: Iterable<String>,
    headers: () -> Map<String, String>,
) {
    CopyAppProtocol.logoutCopyAccount(this, siteId, apiHosts, headers)
}
