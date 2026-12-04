package com.raven.app

import android.content.Context
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.security.PrivacyLockStore
import com.raven.app.feature.settings.AppLockSessionCoordinator
import java.security.SecureRandom
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

@SdkSuppress(minSdkVersion = Build.VERSION_CODES.Q)
class SettingsPinWindowsAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun eachPinSheetSecuresItsWindowAndRestoresTheHostPolicy() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dependencies = GlobalContext.get()
        val preferences = dependencies.get<PreferencesRepository>()
        val lock = dependencies.get<AppLockSessionCoordinator>()
        val vault = dependencies.get<PrivacyLockStore>()
        val settings = runBlocking { preferences.currentSettings() }
        check(!vault.hasPin() && !vault.hasDecoyPin()) { "Use a clean test installation" }
        val pin = (100000 + SecureRandom().nextInt(900000)).toString()
        vault.setPin(pin)
        try {
            if (settings.appLockExplicitlyDisabled) runBlocking { preferences.setAppLockEnabled(true) }
            // The fixture writes directly to the vault, without the normal PIN setup event.
            // Let the real lock coordinator observe it before testing unrelated window settings.
            val configured = runBlocking { preferences.currentSettings() }
            onMain { lock.onSettingsLoaded(configured) }
            val intent = MainActivityIntentContract.createNavigateIntent(context, RavenRoute.Settings(section = "privacy"))
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                compose.waitUntil(10_000) { lock.state.value.lockInitialized }
                if (lock.state.value.isLocked) assertTrue(runBlocking { lock.verifyPin(pin) })
                lateinit var host: MainActivity
                scenario.onActivity { host = it }
                compose.waitUntil(15_000) { compose.onNodeWithTag("settings_screen").isDisplayed() }
                for (secure in listOf(false, true)) {
                    runBlocking { preferences.setPrivacyScreenSecure(secure) }
                    compose.waitUntil(5_000) { onMain { host.window.attributes.secure == secure } }
                    verifySheet(host, secure, "settings_pin_setup_row", "settings_pin_new_input")
                    verifySheet(host, secure, "settings_decoy_pin_row", "settings_decoy_new_pin_input")
                    verifySheet(host, secure, "settings_app_lock_switch", "settings_disable_lock_pin_input")
                }
            }
        } finally {
            vault.clearPin()
            runBlocking {
                if (settings.appLockExplicitlyDisabled) preferences.setAppLockEnabled(false)
                preferences.setPrivacyScreenSecure(settings.privacyScreenSecure)
            }
            val restored = runBlocking { preferences.currentSettings() }
            onMain { lock.onSettingsLoaded(restored) }
        }
    }

    private fun verifySheet(host: MainActivity, secure: Boolean, row: String, sheet: String) {
        val previous = onMain { WindowInspector.getGlobalWindowViews().toSet() }
        compose.onNodeWithTag(row).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onNodeWithTag(sheet).isDisplayed() }
        lateinit var modal: View
        compose.waitUntil(5_000) {
            onMain {
                val view = WindowInspector.getGlobalWindowViews().firstOrNull {
                    it !in previous && (it.layoutParams as? WindowManager.LayoutParams)?.secure == true
                } ?: return@onMain false
                modal = view
                host.window.attributes.secure
            }
        }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(10_000) {
            onMain { modal !in WindowInspector.getGlobalWindowViews() && host.window.attributes.secure == secure }
        }
        Log.i("PinWindowTest", "$sheet secured a separate window, host secure after dismissal = $secure")
    }

    private val WindowManager.LayoutParams.secure: Boolean
        get() = flags and WindowManager.LayoutParams.FLAG_SECURE != 0
}
