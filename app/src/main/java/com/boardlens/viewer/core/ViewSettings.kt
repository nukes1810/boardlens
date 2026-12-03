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

    /**
     * Whether the microscope camera panel is open. Persisted so a bench setup
     * - board open, camera on, panel on the left - comes back as it was left.
     */
    var cameraEnabled: Boolean
        get() = prefs.getBoolean(KEY_CAMERA_ON, false)
        set(value) = prefs.edit().putBoolean(KEY_CAMERA_ON, value).apply()

    /** Which edge of the board the camera panel docks to. See [CameraEdge]. */
    var cameraEdge: Int
        get() = prefs.getInt(KEY_CAMERA_EDGE, CameraEdge.TOP)
        set(value) = prefs.edit().putInt(KEY_CAMERA_EDGE, value).apply()

    /**
     * Feed rotation in degrees, stepped by 90. Microscope bodies mount the
     * camera at any angle; this is how the image is brought back level.
     */
    var cameraRotation: Int
        get() = prefs.getInt(KEY_CAMERA_ROT, 0)
        set(value) = prefs.edit().putInt(KEY_CAMERA_ROT, value).apply()

    /**
     * Horizontal flip of the feed. Many microscope optical paths leave the
     * image mirrored; this is the switch that catches it.
     */
    var cameraMirrored: Boolean
        get() = prefs.getBoolean(KEY_CAMERA_MIRROR, false)
        set(value) = prefs.edit().putBoolean(KEY_CAMERA_MIRROR, value).apply()

    /** Alignment crosshair drawn over the feed. */
    var cameraCrosshair: Boolean
        get() = prefs.getBoolean(KEY_CAMERA_CROSS, true)
        set(value) = prefs.edit().putBoolean(KEY_CAMERA_CROSS, value).apply()

    companion object {
        private const val PREFERENCES = "view"
        private const val KEY_CAMERA_ON = "cameraOn"
        private const val KEY_CAMERA_EDGE = "cameraEdge"
        private const val KEY_CAMERA_ROT = "cameraRotation"
        private const val KEY_CAMERA_MIRROR = "cameraMirrored"
        private const val KEY_CAMERA_CROSS = "cameraCrosshair"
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

/**
 * Which edge of the board area the camera panel docks to. The choice is a
 * bench-layout choice: the camera cable comes out of the microscope on one
 * side, and the panel wants to sit on that side so the cable is not pulled
 * across the board.
 */
object CameraEdge {
    const val TOP = 0
    const val BOTTOM = 1
    const val LEFT = 2
    const val RIGHT = 3
}
