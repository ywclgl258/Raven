package com.raven.app.feature.settings.auth

/** Navigation decision for a main-frame request in the account login flow. */
enum class SiteAuthNavigation {
    ALLOW,
    BLOCK,
    FAIL_TARGET,
}

/** Stages of official site login and permission verification. */
enum class SiteAuthPhase(
    val canVerify: Boolean = false,
    val canRestart: Boolean = true,
) {
    RESETTING(canVerify = false, canRestart = false),
    FORUM(canVerify = true, canRestart = true),
    COPYING_IDENTITY(canVerify = false, canRestart = true),
    LOADING_TARGET(canVerify = false, canRestart = true),
    TARGET_FAILED(canVerify = true, canRestart = true),
    TARGET_READY(canVerify = true, canRestart = true),
    VERIFYING(canVerify = false, canRestart = false);

    fun afterRecreation(): SiteAuthPhase =
        if (this == VERIFYING) TARGET_READY else this
}
