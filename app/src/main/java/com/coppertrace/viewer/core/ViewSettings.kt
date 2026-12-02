package com.coppertrace.viewer.core

import android.content.Context

/**
 * The view options the user sets once and expects to still be set next time:
 * which canvas scheme and which layers are on. Board data itself is never
 * stored here - only these few booleans - so nothing here has to be invalidated
 * when a different board is opened.
 *
 * SharedPreferences rather than DataStore: this is read once when the screen is
 * composed and written on a tap, and a synchronous read of four booleans on the
 * first frame is cheaper than the coroutine plumbing a Flow would need.
 */
class ViewSettings(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    /**
     * Light canvas (dark pads on near-white) rather than the dark copper scheme.
     * Light is the default: on a dense board the dark scheme renders every layer
     * as a glowing shape and the designators disappear, which is the one thing a
     * boardview is for.
     */
    var lightCanvas: Boolean
        get() = prefs.getBoolean(KEY_LIGHT, true)
        set(value) = prefs.edit().putBoolean(KEY_LIGHT, value).apply()

    var showPins: Boolean
        get() = prefs.getBoolean(KEY_PINS, true)
        set(value) = prefs.edit().putBoolean(KEY_PINS, value).apply()

    var showLabels: Boolean
        get() = prefs.getBoolean(KEY_LABELS, true)
        set(value) = prefs.edit().putBoolean(KEY_LABELS, value).apply()

    var showCopper: Boolean
        get() = prefs.getBoolean(KEY_COPPER, true)
        set(value) = prefs.edit().putBoolean(KEY_COPPER, value).apply()

    var showPours: Boolean
        get() = prefs.getBoolean(KEY_POURS, true)
        set(value) = prefs.edit().putBoolean(KEY_POURS, value).apply()

    companion object {
        private const val PREFERENCES = "view"
        private const val KEY_LIGHT = "lightCanvas"
        private const val KEY_PINS = "showPins"
        private const val KEY_LABELS = "showLabels"
        private const val KEY_COPPER = "showCopper"
        private const val KEY_POURS = "showPours"
    }
}
