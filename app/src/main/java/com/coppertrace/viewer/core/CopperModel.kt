package com.coppertrace.viewer.core

/**
 * Routed copper: the `$ROUTES` of a GenCAD board, or the track layers of any
 * other format that carries them.
 *
 * This is the data that separates a board from a parts diagram. The upstream
 * importer kept only the vias and threw the segments away, so on a real CAMCAD
 * board the app drew 3.8k components and none of the 168k copper segments that
 * connect them.
 *
 * Stored structure-of-arrays: 168k segments is 5 arrays of 168k entries, and the
 * renderer walks them in one pass per frame, so anything that costs an object
 * per segment (a `List<Track>`) is 168k allocations on the load path and 168k
 * pointer chases per frame.
 */
class CopperModel(
    val layerCount: Int,
    /** Index into [BoardModel.strings] for each layer name. */
    val layerName: IntArray,
    /** [BoardModel.SIDE_TOP] / [SIDE_BOTTOM] / [SIDE_BOTH] per layer. */
    val layerSide: IntArray,

    val trackCount: Int,
    val trackX1: IntArray,
    val trackY1: IntArray,
    val trackX2: IntArray,
    val trackY2: IntArray,
    /** Copper width in board units; the renderer strokes the segment this wide. */
    val trackWidth: FloatArray,
    val trackLayer: IntArray,
    /** Owning net, or -1 for copper that belongs to no net (board cutouts). */
    val trackNet: IntArray,
    val trackFlags: IntArray,

    val strings: Array<String>,
) {
    fun layerName(i: Int): String =
        if (i in layerName.indices) strings[safePool(layerName[i])] else ""

    private fun safePool(i: Int): Int = if (i in strings.indices) i else 0

    fun trackIsPour(i: Int) = trackFlags[i] and FLAG_TRACK_POUR != 0
    fun trackSide(i: Int) = if (trackLayer[i] in layerSide.indices) layerSide[trackLayer[i]] else BoardModel.SIDE_BOTH

    /**
     * Tracks grouped by layer, as a CSR index: layer [l] owns
     * `layerTrackIndex[layerTrackStart[l] until layerTrackStart[l + 1]]`. The
     * renderer draws one layer at a time, which is what makes per-layer
     * visibility cheap.
     */
    val layerTrackStart: IntArray by lazy { Csr.starts(trackLayer, layerCount) }
    val layerTrackIndex: IntArray by lazy { Csr.order(trackLayer, layerCount, layerTrackStart) }

    /**
     * Tracks grouped by net, so highlighting a net can find its copper. Copper
     * with no net (board cutouts, pour keepouts) is not in this index.
     */
    val netTrackStart: IntArray by lazy { Csr.starts(trackNet, netGroupCount) }
    val netTrackIndex: IntArray by lazy { Csr.order(trackNet, netGroupCount, netTrackStart) }

    private val netGroupCount: Int by lazy { (trackNet.maxOrNull() ?: -1) + 1 }

    /** Half-open range of track indices belonging to net [net]. */
    fun netTrackRange(net: Int): IntRange {
        if (net < 0 || net >= netGroupCount) return IntRange.EMPTY
        return netTrackStart[net] until netTrackStart[net + 1]
    }

    fun layerTrackRange(layer: Int): IntRange {
        if (layer < 0 || layer >= layerCount) return IntRange.EMPTY
        return layerTrackStart[layer] until layerTrackStart[layer + 1]
    }

    /**
     * Spatial index over the copper. Segment boxes, so a query returns the copper
     * that overlaps the window; like every other grid here it may over-report and
     * the caller re-tests each hit.
     */
    val trackGrid: SpatialGrid by lazy { SpatialGrid.ofSegmentArrays(trackX1, trackY1, trackX2, trackY2) }

    companion object {
        /**
         * Thin copper that is a pour/cutout boundary rather than a signal trace.
         * On the MS-V388 board 130k of 168k segments are these, all exactly one
         * unit wide, and they are what makes a poured board legible or not: they
         * are drawn as their own class so they can be dimmed or hidden.
         */
        const val FLAG_TRACK_POUR = 1
    }
}

/** Shared CSR helpers, used by [BoardModel] and [CopperModel]. */
internal object Csr {
    fun starts(keys: IntArray, groups: Int): IntArray {
        val starts = IntArray(groups + 1)
        for (k in keys) if (k in 0 until groups) starts[k + 1]++
        for (g in 1..groups) starts[g] += starts[g - 1]
        return starts
    }

    fun order(keys: IntArray, groups: Int, starts: IntArray): IntArray {
        val order = IntArray(keys.size)
        val cursor = starts.copyOf(groups)
        for (p in keys.indices) {
            val k = keys[p]
            if (k in 0 until groups) order[cursor[k]++] = p
        }
        return order
    }
}
