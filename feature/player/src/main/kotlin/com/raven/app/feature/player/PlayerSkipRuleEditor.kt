package com.raven.app.feature.player

import com.raven.app.core.database.repository.SeriesSkipRuleRepository
import com.raven.app.core.model.SeriesSkipRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class PlayerSkipRuleEditor(
    private val repository: SeriesSkipRuleRepository?,
    private val session: PlayerSessionState,
) {
    private val writes = Mutex()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeRules() {
        val repo = repository ?: return
        session.scope.launch {
            combine(
                session.activeTarget,
                session.localState.map { it.ui.detail }.distinctUntilChanged(),
            ) { target, detail ->
                target?.let {
                    it.siteId to PlayerSkipRuleEngine.resolveSeriesKey(it.mediaId, it.title, detail)
                }
            }.distinctUntilChanged().flatMapLatest { pair ->
                if (pair == null) {
                    flowOf<Pair<String, SeriesSkipRule?>>("" to null)
                } else {
                    repo.observeRule(pair.first, pair.second).map { rule -> pair.second to rule }
                }
            }.collect { (seriesKey, rule) ->
                session.localState.update { it.copy(ui = it.ui.copy(activeSkipSeriesKey = seriesKey, activeSkipRule = rule)) }
            }
        }
    }

    fun save(introStartSeconds: Int, introEndSeconds: Int, outroDurationSeconds: Int, autoSkip: Boolean) {
        val repo = repository ?: return
        val target = session.activeTarget.value ?: return
        val seriesKey = seriesKeyFor(target)
        val introStartMs = introStartSeconds.coerceAtLeast(0) * 1_000L
        val introEndMs = if (introEndSeconds > introStartSeconds) introEndSeconds * 1_000L else 0L
        val outroMs = outroDurationSeconds.coerceAtLeast(0) * 1_000L
        if (introEndMs == 0L && outroMs == 0L) {
            clear()
            return
        }
        val rule = SeriesSkipRule(
            siteId = target.siteId,
            seriesKey = seriesKey,
            introStartMs = introStartMs,
            introEndMs = introEndMs,
            outroStartMs = outroMs,
            autoSkip = autoSkip,
            updatedAt = session.clockMs(),
        )
        edit(target, seriesKey, "已保存本地跳过规则", "无法保存跳过规则") { repo.saveRule(rule) }
    }

    fun clear() {
        val repo = repository ?: return
        val target = session.activeTarget.value ?: return
        val seriesKey = seriesKeyFor(target)
        edit(target, seriesKey, "已清除该系列跳过规则", "无法清除跳过规则") {
            repo.deleteRule(target.siteId, seriesKey)
            null
        }
    }

    private fun seriesKeyFor(target: PlayerLaunchArgs): String =
        PlayerSkipRuleEngine.resolveSeriesKey(target.mediaId, target.title, session.localState.value.ui.detail)

    private fun edit(
        target: PlayerLaunchArgs,
        seriesKey: String,
        successMessage: String,
        failureMessage: String,
        write: suspend () -> SeriesSkipRule?,
    ) {
        session.scope.launch {
            writes.withLock {
                applyEdit(target, seriesKey, successMessage, failureMessage, write)
            }
        }
    }

    private suspend fun applyEdit(
        target: PlayerLaunchArgs,
        seriesKey: String,
        successMessage: String,
        failureMessage: String,
        write: suspend () -> SeriesSkipRule?,
    ) {
        val saved = try {
            withContext(session.dispatchers.io) { write() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val detail = error.message?.takeIf(String::isNotBlank)
            val message = listOfNotNull(failureMessage, detail).joinToString("：")
            session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage(message))
            return
        }
        session.localState.update {
            if (session.activeTarget.value?.siteId != target.siteId || it.ui.activeSkipSeriesKey != seriesKey) {
                return@update it
            }
            it.copy(
                ui = it.ui.copy(
                    activeSkipRule = saved,
                ),
                activeSkipPrompt = null,
                dismissedIntroForKey = null,
                dismissedOutroForKey = null,
                autoSkippedIntroForKey = null,
            )
        }
        session.sideEffects.tryEmit(PlayerSideEffect.ShowMessage(successMessage))
    }
}
