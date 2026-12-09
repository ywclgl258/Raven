package com.raven.app.core.database.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.model.ThemeMode

/** Appearance and accessibility toggles: theme, dynamic color, motion, haptics and sound. */
class AppearanceSettingsStore internal constructor(private val store: DataStore<Preferences>) {

    suspend fun setThemeMode(mode: ThemeMode) = store.setPreference(Keys.THEME_MODE, mode.name)

    suspend fun setDynamicColorEnabled(enabled: Boolean) = store.setPreference(Keys.DYNAMIC_COLOR_ENABLED, enabled)

    suspend fun setReduceTransparency(enabled: Boolean) = store.setPreference(Keys.REDUCE_TRANSPARENCY, enabled)

    suspend fun setUiSoundEffectsEnabled(enabled: Boolean) = store.setPreference(Keys.UI_SOUND_EFFECTS_ENABLED, enabled)

    suspend fun setReduceMotion(enabled: Boolean) = store.setPreference(Keys.REDUCE_MOTION, enabled)

    suspend fun setHapticFeedbackEnabled(enabled: Boolean) = store.setPreference(Keys.HAPTIC_FEEDBACK, enabled)

    suspend fun setRailExtended(enabled: Boolean) = store.setPreference(Keys.RAIL_EXTENDED, enabled)
}
