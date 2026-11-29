package com.raven.app.feature.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The package manager owns this device-local setting across app updates and process restarts. */
class LauncherAppearance(context: Context) {
    enum class Alias(className: String, val defaultEnabled: Boolean = false) {
        DEFAULT("LauncherDefault", defaultEnabled = true),
        NOTES("LauncherNotes"),
        CALCULATOR("LauncherCalc"),
        READER("LauncherReader"),
        ;

        val className: String = "com.raven.app.$className"

        fun component(packageName: String): ComponentName = ComponentName(packageName, className)
    }

    private val packageName = context.packageName
    private val packageManager = context.packageManager
    private val _activeAlias = MutableStateFlow(readActiveAlias())
    val activeAlias = _activeAlias.asStateFlow()

    @Suppress("DEPRECATION")
    fun label(alias: Alias): String = packageManager
        .getActivityInfo(alias.component(packageName), PackageManager.MATCH_DISABLED_COMPONENTS)
        .loadLabel(packageManager).toString()

    @Synchronized
    fun select(alias: Alias) {
        val previous = Alias.entries.associateWith(::componentState)
        val changes = linkedMapOf(alias to PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        Alias.entries.filterNot { it == alias }.forEach { changes[it] = PackageManager.COMPONENT_ENABLED_STATE_DISABLED }
        val pending = changes.filter { (entry, state) ->
            isEnabled(entry, previous.getValue(entry)) != (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (pending.isNotEmpty()) {
                    packageManager.setComponentEnabledSettings(pending.map { (entry, state) ->
                        PackageManager.ComponentEnabledSetting(entry.component(packageName), state, PackageManager.DONT_KILL_APP)
                    })
                }
            } else {
                // Keep an entry available even if the process stops in the middle of a switch.
                try {
                    pending.forEach { (entry, state) -> setComponentState(entry, state) }
                } catch (failure: RuntimeException) {
                    val originallyEnabled = previous.filter { (entry, state) -> isEnabled(entry, state) }
                    runCatching {
                        originallyEnabled.forEach { (entry, state) -> setComponentState(entry, state) }
                        previous.filterKeys { it !in originallyEnabled }
                            .forEach { (entry, state) -> setComponentState(entry, state) }
                    }.onFailure(failure::addSuppressed)
                    throw failure
                }
            }
        } finally {
            _activeAlias.value = readActiveAlias()
        }
    }

    private fun readActiveAlias(): Alias = Alias.entries.firstOrNull { isEnabled(it, componentState(it)) } ?: Alias.DEFAULT

    private fun componentState(alias: Alias): Int = packageManager.getComponentEnabledSetting(alias.component(packageName))

    private fun isEnabled(alias: Alias, state: Int): Boolean = when (state) {
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> alias.defaultEnabled
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        else -> false
    }

    private fun setComponentState(alias: Alias, state: Int) {
        packageManager.setComponentEnabledSetting(alias.component(packageName), state, PackageManager.DONT_KILL_APP)
    }
}
