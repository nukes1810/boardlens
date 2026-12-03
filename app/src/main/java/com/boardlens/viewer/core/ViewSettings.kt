package com.boardlens.viewer.core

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

    /**
     * Keep the screen awake while the app is open. Repair work has both hands in
     * the board - a screen that sleeps mid-probe is the one thing a phone is
     * worse at than a laptop here.
     */
    var keepScreenOn: Boolean
        get() = prefs.getBoolean(KEY_KEEP_ON, false)
        set(value) = prefs.edit().putBoolean(KEY_KEEP_ON, value).apply()

    /**
     * Part-label size as an index into [LabelSize]. The renderer sizes each
     * designator to its part; this scales the whole range for tired eyes and
     * small phones.
     */
    var labelSize: Int
        get() = prefs.getInt(KEY_LABEL_SIZE, LabelSize.NORMAL)
        set(value) = prefs.edit().putInt(KEY_LABEL_SIZE, value).apply()

    /**
     * Mils rather than millimetres as the primary unit for measurements. US
     * datasheets and most repair culture think in mils; the other unit stays
     * as the secondary line either way.
     */
    var measureMils: Boolean
        get() = prefs.getBoolean(KEY_MEASURE_MILS, false)
        set(value) = prefs.edit().putBoolean(KEY_MEASURE_MILS, value).apply()

    companion object {
        private const val PREFERENCES = "view"
        private const val KEY_LIGHT = "lightCanvas"
        private const val KEY_PINS = "showPins"
        private const val KEY_LABELS = "showLabels"
        private const val KEY_COPPER = "showCopper"
        private const val KEY_POURS = "showPours"
        private const val KEY_NET = "netDisplay"
        private const val KEY_KEEP_ON = "keepScreenOn"
        private const val KEY_LABEL_SIZE = "labelSize"
        private const val KEY_MEASURE_MILS = "measureMils"
    }
}

/**
 * The part-label size choices in the settings sheet, as indices into
 * [scale]: the renderer's own part-fitted sizing is multiplied by this.
 */
object LabelSize {
    const val SMALL = 0
    const val NORMAL = 1
    const val LARGE = 2

    fun scale(index: Int): Float = when (index) {
        SMALL -> 0.75f
        LARGE -> 1.4f
        else -> 1f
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
