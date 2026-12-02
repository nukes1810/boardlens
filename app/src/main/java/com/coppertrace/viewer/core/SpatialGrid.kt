package com.coppertrace.viewer.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Uniform grid index over board-space geometry, built once per board.
 *
 * Drawing and hit-testing used to walk every pin and every part on every frame,
 * so the cost tracked the size of the file instead of the size of the screen: a
 * 50k-pin board paid 50k side checks plus 50k bounds comparisons per frame to
 * draw the few hundred pads that were actually visible. The grid makes that cost
 * proportional to what is on screen.
 *
 * Two shapes are supported: points (pins) and axis-aligned boxes (component
 * outlines, board edge segments). A box that overlaps several cells is stored in
 * each of them, so a query can reach the same item twice; [query] removes the
 * duplicates with a stamp array. Items whose box covers a large share of the
 * board go into a small overflow list instead, which keeps the index from
 * exploding in size and keeps a zoomed-out query cheap.
 *
 * Not thread safe. [query] reuses one output buffer, so the returned array is
 * only valid until the next [query] on the same instance, and queries must not
 * be nested.
 *
 * [query] is a conservative cell-overlap filter, not an exact one: it can report
 * an item that sits in an overlapping cell but outside the window. Callers must
 * re-test each hit, which is what the renderer and [BoardRenderer.hitTest] do.
 * What the index guarantees is that no overlapping item is missed.
 */
class SpatialGrid private constructor(
    private val originX: Float,
    private val originY: Float,
    private val cellW: Float,
    private val cellH: Float,
    private val cols: Int,
    private val rows: Int,

    /**
     * Cell -> start offset into [items]: the entries of cell k are
     * `items[cellStart[k] until cellStart[k + 1]]`.
     */
    private val cellStart: IntArray,
    private val items: IntArray,

    /** Packed minX,minY,maxX,maxY,index for the items too large for the grid. */
    private val overflow: FloatArray,

    /** True when an item can appear in more than one cell, so results need de-duplicating. */
    private val dedup: Boolean,
    itemCount: Int,
) {

    // Indexed by item id, not by cell: it records which generation last reported
    // that item. Sized up front so the overflow path cannot run off the end when
    // every item of a grid ended up in the overflow list.
    private var stamps = if (dedup) IntArray(max(1, itemCount)) else IntArray(0)
    private var generation = 0
    private var out = IntArray(64)

    /** Number of valid entries in the array returned by the last [query]. */
    var queryCount = 0
        private set

    /**
     * Fills the result buffer with every item whose cell overlaps
     * [minX]..[maxX] / [minY]..[maxY]. Read [queryCount] entries from the
     * returned array.
     */
    fun query(minX: Float, minY: Float, maxX: Float, maxY: Float): IntArray {
        queryCount = 0
        if (cols <= 0 || rows <= 0) return out
        nextGeneration()
        var n = 0

        val c0 = col(minX)
        val c1 = col(maxX)
        val r0 = row(minY)
        val r1 = row(maxY)

        var r = r0
        while (r <= r1) {
            val base = r * cols
            var cell = base + c0
            val last = base + c1
            while (cell <= last) {
                val end = cellStart[cell + 1]
                var i = cellStart[cell]
                while (i < end) {
                    val item = items[i++]
                    if (dedup) {
                        if (stamps[item] == generation) continue
                        stamps[item] = generation
                    }
                    if (n == out.size) out = out.copyOf(out.size * 2)
                    out[n++] = item
                }
                cell++
            }
            r++
        }

        var k = 0
        while (k < overflow.size) {
            // The overflow list holds the handful of items that span most of the
            // board, so test those properly instead of reporting them for every
            // query.
            if (overflow[k] <= maxX && overflow[k + 2] >= minX &&
                overflow[k + 1] <= maxY && overflow[k + 3] >= minY
            ) {
                val item = overflow[k + 4].toInt()
                if (!dedup || stamps[item] != generation) {
                    if (dedup) stamps[item] = generation
                    if (n == out.size) out = out.copyOf(out.size * 2)
                    out[n++] = item
                }
            }
            k += 5
        }

        queryCount = n
        return out
    }

    /** Total cells, used by the frame log and the tests. */
    val cellCount: Int get() = cols * rows

    /** Number of index entries, used by the tests. */
    val entryCount: Int get() = items.size

    private fun nextGeneration() {
        if (generation == Int.MAX_VALUE) {
            stamps.fill(0)
            generation = 1
        } else {
            generation++
        }
    }

    private fun col(x: Float): Int = (((x - originX) / cellW).toInt()).coerceIn(0, cols - 1)

    private fun row(y: Float): Int = (((y - originY) / cellH).toInt()).coerceIn(0, rows - 1)

    companion object {
        /** Upper bound on grid size: 65k cells is ~256 KB of cell offsets. */
        private const val MAX_CELLS = 65_536
        private const val MIN_CELLS = 16

        /**
         * An item spanning more cells than this is cheaper to test directly on
         * every query than to duplicate across the grid, so it goes to the
         * overflow list. It also bounds the index size at ~16 entries per item.
         */
        private const val MAX_SPAN_CELLS = 16

        /** Grid over point items, e.g. pin positions. */
        fun ofPoints(xs: FloatArray, ys: FloatArray): SpatialGrid {
            val n = min(xs.size, ys.size)
            val b = Builder(n, dedup = false)
            for (i in 0 until n) b.add(i, xs[i], ys[i])
            return b.build()
        }

        /** Grid over axis-aligned boxes, e.g. component outlines. */
        fun ofBoxes(minXs: FloatArray, minYs: FloatArray, maxXs: FloatArray, maxYs: FloatArray): SpatialGrid {
            val n = min(minXs.size, min(minYs.size, min(maxXs.size, maxYs.size)))
            val b = Builder(n, dedup = true)
            for (i in 0 until n) b.addBox(i, minXs[i], minYs[i], maxXs[i], maxYs[i])
            return b.build()
        }

        /** Grid over packed x1,y1,x2,y2 segment pairs, e.g. the board edge. */
        fun ofSegments(segments: IntArray): SpatialGrid {
            val n = segments.size / 4
            val b = Builder(n, dedup = true)
            var i = 0
            while (i + 3 < segments.size) {
                val x1 = segments[i].toFloat()
                val y1 = segments[i + 1].toFloat()
                val x2 = segments[i + 2].toFloat()
                val y2 = segments[i + 3].toFloat()
                b.addBox(i / 4, min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2))
                i += 4
            }
            return b.build()
        }

        /**
         * Grid over structure-of-arrays segments, e.g. routed copper. Same index
         * space as [ofSegments] (the track number, not a quad offset), but it does
         * not need the tracks packed into one array first, which for 168k segments
         * is another 2.7 MB held twice at once.
         */
        fun ofSegmentArrays(x1: IntArray, y1: IntArray, x2: IntArray, y2: IntArray): SpatialGrid {
            val n = minOf(x1.size, minOf(y1.size, minOf(x2.size, y2.size)))
            val b = Builder(n, dedup = true)
            for (i in 0 until n) {
                b.addBox(
                    i,
                    min(x1[i], x2[i]).toFloat(), min(y1[i], y2[i]).toFloat(),
                    max(x1[i], x2[i]).toFloat(), max(y1[i], y2[i]).toFloat(),
                )
            }
            return b.build()
        }
    }

    /**
     * Collects item boxes, then lays the grid out with a counting sort. The extent
     * comes from the items themselves rather than the board bounding box, because
     * a file can hold geometry outside the box the parser reported.
     */
    private class Builder(private val n: Int, private val dedup: Boolean) {
        private val minXs = FloatArray(n)
        private val minYs = FloatArray(n)
        private val maxXs = FloatArray(n)
        private val maxYs = FloatArray(n)
        private val used = BooleanArray(n)
        private var added = 0

        private var loX = Float.MAX_VALUE
        private var loY = Float.MAX_VALUE
        private var hiX = -Float.MAX_VALUE
        private var hiY = -Float.MAX_VALUE

        /** Adds a point item. */
        fun add(index: Int, x: Float, y: Float) = addBox(index, x, y, x, y)

        fun addBox(index: Int, minX: Float, minY: Float, maxX: Float, maxY: Float) {
            if (index < 0 || index >= n) return
            // A NaN or reversed box would index outside the grid; normalise it.
            val x0 = minOr(minX, maxX)
            val x1 = maxOr(minX, maxX)
            val y0 = minOr(minY, maxY)
            val y1 = maxOr(minY, maxY)
            minXs[index] = x0
            minYs[index] = y0
            maxXs[index] = x1
            maxYs[index] = y1
            if (x0 < loX) loX = x0
            if (y0 < loY) loY = y0
            if (x1 > hiX) hiX = x1
            if (y1 > hiY) hiY = y1
            used[index] = true
            added++
        }

        fun build(): SpatialGrid {
            val empty = !(loX.isFinite() && loY.isFinite() && hiX.isFinite() && hiY.isFinite()) || loX > hiX || loY > hiY
            val originX = if (empty) 0f else loX
            val originY = if (empty) 0f else loY
            val extentX = if (empty) 1f else hiX - loX
            val extentY = if (empty) 1f else hiY - loY

            // About one cell per item, kept square-ish, and bounded so a huge
            // board cannot ask for a million mostly empty cells.
            val target = (added * 2).coerceIn(MIN_CELLS, MAX_CELLS)
            val aspect = if (extentY > 0f) extentX / extentY else 1f
            val cols = sqrt(target * max(1e-6f, aspect)).toInt().coerceIn(1, MAX_CELLS)
            val rows = (target / cols).coerceIn(1, MAX_CELLS / cols)

            val cellW = if (extentX > 0f) extentX / cols else 1f
            val cellH = if (extentY > 0f) extentY / rows else 1f

            val cells = cols * rows
            val counts = IntArray(cells)
            val isOverflow = BooleanArray(n)
            for (i in 0 until n) {
                if (!used[i]) continue
                val c0 = colOf(minXs[i], originX, cellW, cols)
                val c1 = colOf(maxXs[i], originX, cellW, cols)
                val r0 = rowOf(minYs[i], originY, cellH, rows)
                val r1 = rowOf(maxYs[i], originY, cellH, rows)
                val span = (c1 - c0 + 1) * (r1 - r0 + 1)
                if (dedup && span > MAX_SPAN_CELLS) {
                    isOverflow[i] = true
                    continue
                }
                var r = r0
                while (r <= r1) {
                    val base = r * cols
                    var c = c0
                    while (c <= c1) counts[base + c++]++
                    r++
                }
            }

            val cellStart = IntArray(cells + 1)
            for (c in 0 until cells) cellStart[c + 1] = cellStart[c] + counts[c]
            val items = IntArray(cellStart[cells])
            val cursor = cellStart.copyOf(cells)
            for (i in 0 until n) {
                if (!used[i] || isOverflow[i]) continue
                val c0 = colOf(minXs[i], originX, cellW, cols)
                val c1 = colOf(maxXs[i], originX, cellW, cols)
                val r0 = rowOf(minYs[i], originY, cellH, rows)
                val r1 = rowOf(maxYs[i], originY, cellH, rows)
                var r = r0
                while (r <= r1) {
                    val base = r * cols
                    var c = c0
                    while (c <= c1) items[cursor[base + c++]++] = i
                    r++
                }
            }

            var overflowCount = 0
            for (i in 0 until n) if (isOverflow[i]) overflowCount++
            val overflow = FloatArray(overflowCount * 5)
            var k = 0
            for (i in 0 until n) {
                if (!isOverflow[i]) continue
                overflow[k] = minXs[i]
                overflow[k + 1] = minYs[i]
                overflow[k + 2] = maxXs[i]
                overflow[k + 3] = maxYs[i]
                overflow[k + 4] = i.toFloat()
                k += 5
            }

            return SpatialGrid(
                originX = originX,
                originY = originY,
                cellW = cellW,
                cellH = cellH,
                cols = cols,
                rows = rows,
                cellStart = cellStart,
                items = items,
                overflow = overflow,
                dedup = dedup,
                itemCount = n,
            )
        }

        private fun colOf(x: Float, origin: Float, size: Float, count: Int): Int =
            (((x - origin) / size).toInt()).coerceIn(0, count - 1)

        private fun rowOf(y: Float, origin: Float, size: Float, count: Int): Int =
            (((y - origin) / size).toInt()).coerceIn(0, count - 1)

        private fun minOr(a: Float, b: Float): Float =
            if (a.isNaN()) b else if (b.isNaN()) a else min(a, b)

        private fun maxOr(a: Float, b: Float): Float =
            if (a.isNaN()) b else if (b.isNaN()) a else max(a, b)
    }
}
