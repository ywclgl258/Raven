package com.raven.app.core.designsystem.state

/** Semantic test tag applied to site switcher roots participating in the v3.1 state machine. */
const val RAVEN_SITE_SWITCH_STATE_TAG: String = "site_switch_state"

/** Minimum site count threshold above which the site switcher renders a search filter field. */
const val RAVEN_SITE_SEARCH_THRESHOLD: Int = 8

/** Returns `true` when [siteCount] exceeds [RAVEN_SITE_SEARCH_THRESHOLD] (`> 8`). */
fun shouldShowSiteSwitcherSearch(siteCount: Int): Boolean = siteCount > RAVEN_SITE_SEARCH_THRESHOLD
