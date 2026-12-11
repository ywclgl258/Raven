package com.raven.app.feature.player

import kotlinx.coroutines.flow.update

internal class PlayerSkipPrompts(
    private val session: PlayerSessionState,
    private val playback: PlayerPlaybackPort,
    private val progressPolicy: PlayerProgressPolicy,
    private val queueHasNext: () -> Boolean,
    private val advanceQueue: () -> Boolean,
    private val seekTo: (Long) -> Unit,
) {
    private val localState = session.localState

    fun executeSkipPrompt() {
        val target = session.activeTarget.value ?: return
        val prompt = localState.value.activeSkipPrompt ?: return
        dismissPrompt(target, prompt)
        if (prompt.kind == SkipPromptKind.OUTRO && queueHasNext()) {
            advanceQueue()
        } else {
            seekTo(prompt.targetPositionMs)
            session.postNotice(if (prompt.kind == SkipPromptKind.INTRO) "已跳过片头" else "已跳过片尾")
        }
    }

    fun dismissSkipPrompt() {
        val target = session.activeTarget.value ?: return
        val prompt = localState.value.activeSkipPrompt ?: return
        dismissPrompt(target, prompt)
    }

    private fun dismissPrompt(target: PlayerLaunchArgs, prompt: ActiveSkipPrompt) {
        localState.update {
            it.copy(
                activeSkipPrompt = null,
                dismissedIntroForKey = if (prompt.kind == SkipPromptKind.INTRO) target.compositeKey else it.dismissedIntroForKey,
                dismissedOutroForKey = if (prompt.kind == SkipPromptKind.OUTRO) target.compositeKey else it.dismissedOutroForKey,
            )
        }
    }

    fun evaluateSkipRuleTick(): ActiveSkipPrompt? {
        val target = session.activeTarget.value ?: return null
        val engine = playback.state.value
        if (!engine.isInitialized || engine.siteId != target.siteId || engine.mediaId != target.mediaId) {
            if (localState.value.activeSkipPrompt != null) {
                localState.update { it.copy(activeSkipPrompt = null) }
            }
            return null
        }
        val local = localState.value
        val rule = local.ui.activeSkipRule
        if (rule == null) {
            if (local.activeSkipPrompt != null) {
                localState.update { it.copy(activeSkipPrompt = null) }
            }
            return null
        }
        val positionMs = progressPolicy.currentPlaybackPositionMs()
        val durationMs = progressPolicy.currentEffectiveDurationMs()
        val prompt = PlayerSkipRuleEngine.evaluatePrompt(
            rule = rule,
            positionMs = positionMs,
            durationMs = durationMs,
            introDismissed = local.dismissedIntroForKey == target.compositeKey,
            outroDismissed = local.dismissedOutroForKey == target.compositeKey,
        )
        if (prompt != null &&
            prompt.autoSkip &&
            prompt.kind == SkipPromptKind.INTRO &&
            engine.isPlaying &&
            local.autoSkippedIntroForKey != target.compositeKey
        ) {
            localState.update {
                it.copy(
                    autoSkippedIntroForKey = target.compositeKey,
                    dismissedIntroForKey = target.compositeKey,
                    activeSkipPrompt = null,
                )
            }
            playback.seekTo(prompt.targetPositionMs)
            session.postNotice("已自动跳过片头")
            return null
        }
        if (local.activeSkipPrompt != prompt) {
            localState.update { it.copy(activeSkipPrompt = prompt) }
        }
        return prompt
    }
}
