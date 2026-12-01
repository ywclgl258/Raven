package com.raven.app

import android.view.KeyEvent
import android.view.Window
import com.raven.app.feature.reader.ReaderWindowSession

internal class MainReaderWindow(private val window: Window) {
    private var volumeKeyHandler: ((up: Boolean, isLongPress: Boolean) -> Boolean)? = null
    private var volumeKeyConsumedDown: Boolean = false
    private var volumeLongPressTriggered: Boolean = false
    private var readerKeyboardHandler: ((KeyEvent) -> Boolean)? = null
    private val readerWindowController = ReaderWindowHostController(
        applySystemBarsVisible = ::setSystemBarsVisible,
        applyReaderBrightness = ::setReaderBrightness,
        applyKeepScreenOn = ::setKeepScreenOn,
        applyVolumeKeyHandler = ::registerVolumeKeyHandler,
    )

    fun setSystemBarsVisible(visible: Boolean) = window.showSystemBars(visible)
    fun setReaderBrightness(value: Float) = window.applyMediaBrightness(value)
    fun setKeepScreenOn(enabled: Boolean) = window.keepMediaScreenOn(enabled)

    fun registerReaderKeyboardHandler(handler: (KeyEvent) -> Boolean): () -> Unit {
        readerKeyboardHandler = handler
        return { if (readerKeyboardHandler === handler) readerKeyboardHandler = null }
    }

    fun registerVolumeKeyHandler(
        handler: ((up: Boolean, isLongPress: Boolean) -> Boolean)?,
    ) {
        volumeKeyHandler = handler
        if (handler == null) {
            volumeKeyConsumedDown = false
            volumeLongPressTriggered = false
        }
    }

    fun acquireReaderWindowSession(sessionToken: String): ReaderWindowSession =
        readerWindowController.acquireSession(sessionToken)

    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (readerKeyboardHandler?.invoke(event) == true) return true
        val handler = volumeKeyHandler
        if (handler != null &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            val isUp = keyCode == KeyEvent.KEYCODE_VOLUME_UP
            if (event.repeatCount == 0) {
                volumeLongPressTriggered = false
                volumeKeyConsumedDown = handler(isUp, false)
                if (volumeKeyConsumedDown) return true
            } else if (volumeKeyConsumedDown) {
                if (!volumeLongPressTriggered && (event.isLongPress || event.repeatCount >= 1)) {
                    volumeLongPressTriggered = handler(isUp, true)
                }
                return true
            }
        }
        return false
    }

    fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (readerKeyboardHandler?.invoke(event) == true) return true
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            volumeKeyConsumedDown
        ) {
            volumeKeyConsumedDown = false
            volumeLongPressTriggered = false
            return true
        }
        return false
    }
}
