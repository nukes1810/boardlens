package com.coppertrace.viewer.core

import android.content.Context

/**
 * The view options the user sets once and expects to still be set next time:
 * which canvas scheme, which layers are on, and how a highlighted net is drawn.
 * Board data itself is never stored here - only these few flags - so nothing here
 * has to be invalidated when a different board is opened.
 *
 * SharedPreferences rather than DataStore: this is read once when the screen is
 * composed and written on a tap, and a synchronous read of a handful of flags on
 * the first frame is cheaper than the coroutine plumbing a Flow would need.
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

    /**
     * How a highlighted net is drawn: its routed copper, the ratsnest lines
     * between its pads, or both. Stored as the [NetDisplay] bits.
     */
    var netDisplay: Int
        get() = prefs.getInt(KEY_NET, NetDisplay.BOTH)
        set(value) = prefs.edit().putInt(KEY_NET, value).apply()

    companion object {
        private const val PREFERENCES = "view"
        private const val KEY_LIGHT = "lightCanvas"
        private const val KEY_PINS = "showPins"
        private const val KEY_LABELS = "showLabels"
        private const val KEY_COPPER = "showCopper"
        private const val KEY_POURS = "showPours"
        private const val KEY_NET = "netDisplay"
    }
}

/**
 * How a highlighted net is painted on the board, as bits so [BOTH] is the two
 * flags together.
 *
 * The two views answer different questions. The traces are the physical truth -
 * where the copper actually runs, including where it dives under a part. The
 * ratsnest is the logical truth - which pads belong together - and it survives a
 * net whose routing is hidden under a pour or a heat-spreader footprint, which is
 * exactly the net you are trying to follow.
 */
object NetDisplay {
    const val TRACES = 1
    const val WEB = 2
    const val BOTH = TRACES or WEB

    /** The mode that follows [mode] when the chip is tapped. */
    fun next(mode: Int): Int = when (mode) {
        TRACES -> WEB
        WEB -> BOTH
        else -> TRACES
    }
}
