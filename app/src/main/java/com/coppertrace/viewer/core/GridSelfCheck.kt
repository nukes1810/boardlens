package com.coppertrace.viewer.core

import kotlin.math.abs
import kotlin.random.Random

/**
 * Cross-checks the board's spatial grids against a brute-force scan, using the
 * board that was just loaded.
 *
 * The renderer draws only what the index reports, so a grid that misses an item
 * makes geometry silently disappear with no other symptom - the worst kind of bug
 * in this app. [SpatialGrid] is covered by unit tests on synthetic data; this runs
 * the same guarantee against real files, on the device, once per load.
 *
 * The guarantee being checked is one-directional on purpose: the grid answers at
 * cell granularity, so it may report an item that does not actually overlap the
 * window (the renderer re-tests every hit). It may never omit one that does.
 *
 * Debug builds only: it is O(items) per window.
 */
internal object GridSelfCheck {

    class Report(
        val windows: Int,
        /** Items a linear scan found inside a window but the grid did not report. */
        val misses: Int,
        /** Worst grid-hits / exact-hits ratio, i.e. how much wasted work the cells allow. */
        val worstOverReport: Float,
        /** Pin counts from the tightest window: shows the index is actually selective. */
        val tightestInWindow: Int,
        val totalPins: Int,
    )

    fun run(board: BoardModel, windows: Int = 24, seed: Int = 0x5EED): Report {
        val rnd = Random(seed)
        // Fall back to a span of 1 when the header box is degenerate, so the
        // windows below stay finite.
        val spanX = (board.maxX - board.minX).toFloat().let { if (it > 0f) it else 1f }
        val spanY = (board.maxY - board.minY).toFloat().let { if (it > 0f) it else 1f }
        val originX = if (board.maxX > board.minX) board.minX.toFloat() else 0f
        val originY = if (board.maxY > board.minY) board.minY.toFloat() else 0f

        var misses = 0
        var worstOverReport = 1f
        var tightest = board.pinCount

        // Fractions of the board a window may cover: fully zoomed in, a region,
        // a quadrant, and the whole board.
        val fractions = floatArrayOf(0.0005f, 0.005f, 0.05f, 0.5f, 2f)

        repeat(windows) {
            val f = fractions[rnd.nextInt(fractions.size)]
            val half = abs(f) * minOf(spanX, spanY) * 0.5f
            val cx = originX + rnd.nextFloat() * spanX
            val cy = originY + rnd.nextFloat() * spanY
            val minX = cx - half
            val minY = cy - half
            val maxX = cx + half
            val maxY = cy + half

            misses += checkPoints(board.pinGrid, board.pinX, board.pinY, minX, minY, maxX, maxY)
            val pinExact = exactPointCount(board.pinX, board.pinY, minX, minY, maxX, maxY)
            if (pinExact in 1 until tightest) tightest = pinExact
            worstOverReport = maxOf(worstOverReport, ratio(board, pinExact))

            misses += checkBoxes(
                board.componentGrid, board.compMinX, board.compMinY, board.compMaxX, board.compMaxY,
                minX, minY, maxX, maxY,
            )
            misses += checkSegments(board.outlineGrid, board.outlineSegments, minX, minY, maxX, maxY)
        }

        return Report(windows, misses, worstOverReport, tightest, board.pinCount)
    }

    private fun ratio(board: BoardModel, exact: Int): Float =
        if (exact <= 0) 1f else board.pinGrid.queryCount.toFloat() / exact.toFloat()

    /** Points: exact containment test for the linear scan. */
    private fun checkPoints(
        grid: SpatialGrid,
        xs: FloatArray,
        ys: FloatArray,
        minX: Float, minY: Float, maxX: Float, maxY: Float,
    ): Int {
        val hits = grid.query(minX, minY, maxX, maxY)
        val reported = BooleanArray(xs.size)
        for (i in 0 until grid.queryCount) {
            val id = hits[i]
            if (id in xs.indices) reported[id] = true
        }
        var missed = 0
        for (p in xs.indices) {
            if (xs[p] in minX..maxX && ys[p] in minY..maxY && !reported[p]) missed++
        }
        return missed
    }

    private fun exactPointCount(
        xs: FloatArray,
        ys: FloatArray,
        minX: Float, minY: Float, maxX: Float, maxY: Float,
    ): Int {
        var n = 0
        for (p in xs.indices) {
            if (xs[p] in minX..maxX && ys[p] in minY..maxY) n++
        }
        return n
    }

    /** Axis-aligned boxes: overlap test for the linear scan. */
    private fun checkBoxes(
        grid: SpatialGrid,
        minXs: FloatArray,
        minYs: FloatArray,
        maxXs: FloatArray,
        maxYs: FloatArray,
        minX: Float, minY: Float, maxX: Float, maxY: Float,
    ): Int {
        val hits = grid.query(minX, minY, maxX, maxY)
        val reported = BooleanArray(minXs.size)
        for (i in 0 until grid.queryCount) {
            val id = hits[i]
            if (id in reported.indices) reported[id] = true
        }
        var missed = 0
        for (b in minXs.indices) {
            val overlaps = minXs[b] <= maxX && maxXs[b] >= minX && minYs[b] <= maxY && maxYs[b] >= minY
            if (overlaps && !reported[b]) missed++
        }
        return missed
    }

    private fun checkSegments(
        grid: SpatialGrid,
        segments: IntArray,
        minX: Float, minY: Float, maxX: Float, maxY: Float,
    ): Int {
        val hits = grid.query(minX, minY, maxX, maxY)
        val count = segments.size / 4
        val reported = BooleanArray(count)
        for (i in 0 until grid.queryCount) {
            val id = hits[i]
            if (id in reported.indices) reported[id] = true
        }
        var missed = 0
        var k = 0
        while (k + 3 < segments.size) {
            val loX = minOf(segments[k].toFloat(), segments[k + 2].toFloat())
            val hiX = maxOf(segments[k].toFloat(), segments[k + 2].toFloat())
            val loY = minOf(segments[k + 1].toFloat(), segments[k + 3].toFloat())
            val hiY = maxOf(segments[k + 1].toFloat(), segments[k + 3].toFloat())
            if (loX <= maxX && hiX >= minX && loY <= maxY && hiY >= minY && !reported[k / 4]) missed++
            k += 4
        }
        return missed
    }
}
