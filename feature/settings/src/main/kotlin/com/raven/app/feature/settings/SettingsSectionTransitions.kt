package com.raven.app.feature.settings

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import com.raven.app.core.designsystem.theme.RavenMotion

/**
 * Single-point section expand/collapse transitions aligned to 180ms + HarmonyDecelerationEasing.
 * Swap to `RavenMotion.sectionExpandEnter/Exit` once designsystem unifies it.
 */
internal fun settingsSectionExpandEnter(motionReduced: Boolean): EnterTransition =
    if (motionReduced) {
        EnterTransition.None
    } else {
        expandVertically(
            tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
        ) + fadeIn(
            tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
        )
    }

internal fun settingsSectionExpandExit(motionReduced: Boolean): ExitTransition =
    if (motionReduced) {
        ExitTransition.None
    } else {
        shrinkVertically(
            tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
        ) + fadeOut(
            tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
        )
    }
