package com.raven.app.feature.browse

/**
 * Feed rendering stages.
 *
 * The upstream state used to carry bare strings, so every screen repeated a string-dispatch
 * [when] and a typo stayed invisible to the compiler. Each screen now owns a sealed stage type
 * that lists exactly the states it can render, which makes the dispatch exhaustive by construction
 * and removes the string literals from the rendering layer.
 */

/** Stages of the single-site feed stream ([SiteFeedStream]). */
internal sealed interface SiteFeedStage {
    data object NoSite : SiteFeedStage
    data object Auth : SiteFeedStage
    data object Loading : SiteFeedStage
    data object Error : SiteFeedStage
    data object Empty : SiteFeedStage
    data object Directory : SiteFeedStage
    data object Video : SiteFeedStage
    data object Gallery : SiteFeedStage
}

/** Stages of the single-site search results ([SingleSiteResultsBody]). */
internal sealed interface SearchStage {
    data object Auth : SearchStage
    data object Loading : SearchStage
    data object Error : SearchStage
    data object Empty : SearchStage
    data object Directory : SearchStage
    data object Video : SearchStage
    data object Gallery : SearchStage
}

/** Stages of the explore discovery feed ([ExploreFeedStage]). */
internal sealed interface ExploreStage {
    data object NoSite : ExploreStage
    data object Auth : ExploreStage
    data object Loading : ExploreStage
    data object Error : ExploreStage
    data object Empty : ExploreStage
    data object Video : ExploreStage
    data object Gallery : ExploreStage
}

/** Stages of the site directory list ([SiteDirectoryStageContent]). */
internal sealed interface DirectoryStage {
    data object NoSite : DirectoryStage
    data object Auth : DirectoryStage
    data object Loading : DirectoryStage
    data object Error : DirectoryStage
    data object Empty : DirectoryStage
    data object Content : DirectoryStage
}
