package com.raven.app.feature.player

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Covers the player error overlay: which primary action each error shape offers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerSurfaceErrorTest {

    @get:Rule
    val compose = createComposeRule()

    private fun render(
        message: String = "播放失败",
        requiresAuth: Boolean = false,
        hasExternalPlayers: Boolean = false,
        localLibrary: (() -> Unit)? = null,
        onRetry: () -> Unit = {},
        onAccount: () -> Unit = {},
        onExternal: () -> Unit = {},
        challengeRequired: Boolean = false,
        supportsChallenge: Boolean = false,
        onChallenge: () -> Unit = {},
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalReduceTransparency provides false) {
                RavenTheme {
                    PlayerSurfaceErrorOverlay(
                        message = message,
                        requiresAuth = requiresAuth,
                        hasExternalPlayers = hasExternalPlayers,
                        onRetry = onRetry,
                        onOpenLocalLibrary = localLibrary,
                        onOpenSiteAccount = onAccount,
                        onOpenExternalPlayers = onExternal,
                        challengeRequired = challengeRequired,
                        supportsChallengeVerification = supportsChallenge,
                        onOpenSiteChallenge = onChallenge,
                    )
                }
            }
        }
    }

    @Test
    fun `retry error shows message and a retry action`() {
        var retries = 0
        render(message = "网络连接失败", onRetry = { retries++ })

        compose.onNodeWithText("网络连接失败").assertIsDisplayed()
        compose.onNodeWithTag(PlayerTestTags.PLAYER_ERROR_RETRY).performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun `auth error routes the primary action to the account page`() {
        var retries = 0
        var accounts = 0
        render(requiresAuth = true, onRetry = { retries++ }, onAccount = { accounts++ })

        compose.onNodeWithText("前往登录").performClick()
        compose.runOnIdle {
            assertEquals(1, accounts)
            assertEquals(0, retries)
        }
    }

    @Test
    fun `challenge error offers verification first and retry second`() {
        var retries = 0
        var challenges = 0
        render(
            message = "需要完成安全验证",
            challengeRequired = true,
            supportsChallenge = true,
            onRetry = { retries++ },
            onChallenge = { challenges++ },
        )

        compose.onNodeWithText("打开安全验证").performClick()
        compose.runOnIdle { assertEquals(1, challenges) }
        compose.onNodeWithTag(PlayerTestTags.PLAYER_ERROR_RETRY).performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun `missing local video prefers reopening the local library`() {
        var localOpens = 0
        var retries = 0
        render(localLibrary = { localOpens++ }, onRetry = { retries++ })

        compose.onNodeWithTag(PlayerTestTags.PLAYER_ERROR_OPEN_LOCAL_LIBRARY).performClick()
        compose.runOnIdle {
            assertEquals(1, localOpens)
            assertEquals(0, retries)
        }
    }

    @Test
    fun `external player error offers the off-site playback route`() {
        var externals = 0
        render(hasExternalPlayers = true, onExternal = { externals++ })

        compose.onNodeWithText("站外播放").performClick()
        compose.runOnIdle { assertEquals(1, externals) }
    }
}

