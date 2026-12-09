package com.raven.app.feature.player

import androidx.lifecycle.viewModelScope
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TimeBookmark
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * PlayerViewModel actions as same-package extensions; call sites are unchanged.
 */

internal fun PlayerViewModel.saveCustomTagTranslation(tag: TagRef, chineseName: String) = library.saveCustomTagTranslation(tag, chineseName)

internal fun PlayerViewModel.addTimeBookmark(
        label: String,
        groupName: String = "",
        positionMs: Long = currentPlaybackPositionMs(),
        endPositionMs: Long? = null,
    ) = transport.addTimeBookmark(label, groupName, positionMs, endPositionMs)

internal fun PlayerViewModel.updateTimeBookmark(bookmark: TimeBookmark, label: String, groupName: String) = library.updateTimeBookmark(bookmark, label, groupName)

internal fun PlayerViewModel.deleteTimeBookmark(bookmarkId: String) = library.deleteTimeBookmark(bookmarkId)

internal fun PlayerViewModel.jumpToTimeBookmark(bookmark: TimeBookmark) = transport.jumpToTimeBookmark(bookmark)

internal fun PlayerViewModel.updateAutoContinuePreference(enabled: Boolean) {
        latestAppSettings.update { it.copy(autoContinueQueue = enabled) }
        if (enabled) queueController.maybeStartCountdown() else queueController.clearCountdown()
        viewModelScope.launch { preferencesRepository.playback.setAutoContinueQueue(enabled) }
    }

internal fun PlayerViewModel.selectQueueItem(index: Int): Boolean = queueController.select(index)

internal fun PlayerViewModel.removeQueueItem(index: Int): Boolean = queueController.remove(index)

internal fun PlayerViewModel.confirmAdvanceQueue(): Boolean = queueController.advance()

internal fun PlayerViewModel.cancelAutoContinueCountdown() = queueController.cancelCountdown()

internal fun PlayerViewModel.evaluateAutoContinueTick(nowElapsedMs: Long = session.elapsedRealtimeMs()): Boolean = queueController.evaluateTick(nowElapsedMs)

internal fun PlayerViewModel.endQueue() = queueController.end()

internal suspend fun PlayerViewModel.flushWatchProgress() { activeTarget.value?.let { progressPolicy.flush(it) } }

internal fun PlayerViewModel.currentPlaybackPositionMs(): Long = progressPolicy.currentPlaybackPositionMs()

internal fun PlayerViewModel.saveSkipRule(introStartSeconds: Int, introEndSeconds: Int, outroDurationSeconds: Int, autoSkip: Boolean) =
        skipRuleEditor.save(introStartSeconds, introEndSeconds, outroDurationSeconds, autoSkip)

internal fun PlayerViewModel.clearSkipRule() = skipRuleEditor.clear()

internal fun PlayerViewModel.executeSkipPrompt() = skipPrompts.executeSkipPrompt()

internal fun PlayerViewModel.dismissSkipPrompt() = skipPrompts.dismissSkipPrompt()

internal fun PlayerViewModel.evaluateSkipRuleTick(): ActiveSkipPrompt? = skipPrompts.evaluateSkipRuleTick()
