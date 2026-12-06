package com.raven.app.core.designsystem.state

import androidx.compose.runtime.Immutable

/** Semantic test tag applied to site switcher roots participating in the v3.1 state machine. */
const val RAVEN_SITE_SWITCH_STATE_TAG: String = "site_switch_state"

/** Minimum site count threshold above which the site switcher renders a search filter field. */
const val RAVEN_SITE_SEARCH_THRESHOLD: Int = 8

/** Lifecycle phase of an atomic site switch operation. */
enum class RavenSiteSwitchPhase {
    IDLE,
    SWITCHING,
    SETTLED,
    FAILED,
}

/**
 * Immutable state for an atomic site switch operation.
 *
 * [activeSiteId] remains committed until [RavenSiteSwitchEvent.SwitchSucceeded] arrives, ensuring
 * failures and coroutine cancellations roll back atomically without leaving a half-switched site.
 */
@Immutable
data class RavenSiteSwitchState(
    val activeSiteId: String,
    val pendingSiteId: String? = null,
    val phase: RavenSiteSwitchPhase = RavenSiteSwitchPhase.IDLE,
    val errorMessage: String? = null,
)

/** Events driving [reduceSiteSwitch]. */
sealed interface RavenSiteSwitchEvent {
    data class RequestSwitch(val targetSiteId: String) : RavenSiteSwitchEvent
    data class SwitchSucceeded(val siteId: String) : RavenSiteSwitchEvent
    data class SwitchFailed(val reason: String) : RavenSiteSwitchEvent
    data object SwitchCancelled : RavenSiteSwitchEvent
    data object AcknowledgeSettled : RavenSiteSwitchEvent
}

/**
 * Pure reducer for Raven's 4-phase site switch state machine (`IDLE / SWITCHING / SETTLED / FAILED`).
 *
 * - Re-entry guard: ignores [RavenSiteSwitchEvent.RequestSwitch] while already switching or when
 *   targeting the currently active site.
 * - Failure rollback: preserves [RavenSiteSwitchState.activeSiteId], clears `pendingSiteId`, and
 *   surfaces [RavenSiteSwitchEvent.SwitchFailed.reason].
 * - Cancellation rollback: silently restores [RavenSiteSwitchPhase.IDLE] with `errorMessage = null`
 *   so `CancellationException` is never surfaced as a user-facing error.
 */
fun reduceSiteSwitch(
    state: RavenSiteSwitchState,
    event: RavenSiteSwitchEvent,
): RavenSiteSwitchState = when (event) {
    is RavenSiteSwitchEvent.RequestSwitch -> {
        if (state.phase == RavenSiteSwitchPhase.SWITCHING || event.targetSiteId == state.activeSiteId) {
            state
        } else {
            state.copy(
                pendingSiteId = event.targetSiteId,
                phase = RavenSiteSwitchPhase.SWITCHING,
                errorMessage = null,
            )
        }
    }
    is RavenSiteSwitchEvent.SwitchSucceeded -> {
        if (state.phase != RavenSiteSwitchPhase.SWITCHING ||
            (state.pendingSiteId != null && state.pendingSiteId != event.siteId)
        ) {
            state
        } else {
            RavenSiteSwitchState(
                activeSiteId = event.siteId,
                pendingSiteId = null,
                phase = RavenSiteSwitchPhase.SETTLED,
                errorMessage = null,
            )
        }
    }
    is RavenSiteSwitchEvent.SwitchFailed -> state.copy(
        pendingSiteId = null,
        phase = RavenSiteSwitchPhase.FAILED,
        errorMessage = event.reason,
    )
    RavenSiteSwitchEvent.SwitchCancelled -> state.copy(
        pendingSiteId = null,
        phase = RavenSiteSwitchPhase.IDLE,
        errorMessage = null,
    )
    RavenSiteSwitchEvent.AcknowledgeSettled -> {
        if (state.phase == RavenSiteSwitchPhase.SETTLED) {
            state.copy(phase = RavenSiteSwitchPhase.IDLE, pendingSiteId = null, errorMessage = null)
        } else {
            state
        }
    }
}

/** Returns `true` when [siteCount] exceeds [RAVEN_SITE_SEARCH_THRESHOLD] (`> 8`). */
fun shouldShowSiteSwitcherSearch(siteCount: Int): Boolean = siteCount > RAVEN_SITE_SEARCH_THRESHOLD
