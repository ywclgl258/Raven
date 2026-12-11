package com.raven.app.feature.browse

/** 发现页的动作集合：筛选、站点、加载、卡片、推荐与发现入口。 */
internal data class ExploreScreenActions(
    val filters: ExploreFilterActions,
    val sites: BrowseSiteActions,
    val feed: ExploreFeedActions,
    val media: BrowseCardActions,
    val forYou: ExploreRecommendationActions,
    val discovery: ExploreDiscoveryActions,
)
