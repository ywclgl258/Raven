package com.raven.app

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.feature.browse.toSiteFeedRoute
import com.raven.app.feature.player.PlayerLaunchArgs

@Composable
internal fun SharedLinkNavigation(
    pendingSharedLink: SharedLinkPrompt?,
    onDismissSharedLink: () -> Unit,
    navController: NavHostController,
    hostActions: MainActivityHostActions,
    navigateReaderRoute: (RavenRoute.Reader) -> Unit,
) {
    if (pendingSharedLink != null) {
        SharedLinkConfirmationSheet(
            prompt = pendingSharedLink,
            onDismissRequest = onDismissSharedLink,
            onConfirmOpen = { link ->
                onDismissSharedLink()
                when (link) {
                    is ResolvedLink.Video -> hostActions.launchPlayer(
                        PlayerLaunchArgs(
                            siteId = link.siteId,
                            mediaId = link.id,
                            url = link.canonicalUrl,
                        ),
                    )
                    is ResolvedLink.Audio -> navController.navigate(
                        RavenRoute.AudioWork(
                            siteId = link.siteId.value,
                            mediaId = link.id,
                            url = link.canonicalUrl,
                        ),
                    ) {
                        launchSingleTop = true
                    }
                    is ResolvedLink.Gallery -> {
                        val page = link.pageIndex
                        if (page != null && page > 0) {
                            navigateReaderRoute(
                                RavenRoute.Reader(
                                    siteId = link.siteId.value,
                                    mediaId = link.id,
                                    url = link.canonicalUrl,
                                    startPage = page,
                                ),
                            )
                        } else {
                            navController.navigate(
                                RavenRoute.GalleryDetail(
                                    siteId = link.siteId.value,
                                    mediaId = link.id,
                                    url = link.canonicalUrl,
                                ),
                            )
                        }
                    }
                    is ResolvedLink.Feed -> navController.navigate(link.request.toSiteFeedRoute())
                    is ResolvedLink.Directory -> navController.navigate(
                        RavenRoute.SiteDirectory(
                            siteId = link.siteId.value,
                            section = link.section,
                        ),
                    )
                }
            },
        )
    }
}
