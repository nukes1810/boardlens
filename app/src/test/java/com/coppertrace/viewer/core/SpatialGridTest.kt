package com.coppertrace.viewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * The renderer draws only what the grid reports, so a grid that misses an item
 * makes geometry silently vanish. These tests cross-check the grid against a
 * brute-force scan instead of asserting on a specific cell layout.
 */
class SpatialGridTest {

    /** Everything the grid reports for a window, as a set, rejecting duplicates. */
    private fun gridHits(grid: SpatialGrid, minX: Float, minY: Float, maxX: Float, maxY: Float): Set<Int> {
        val hits = grid.query(minX, minY, maxX, maxY)
        val seen = HashSet<Int>(grid.queryCount)
        for (i in 0 until grid.queryCount) {
            assertTrue("duplicate item ${hits[i]} in one query", seen.add(hits[i]))
        }
        return seen
    }

    private fun linearPointHits(
        xs: FloatArray,
        ys: FloatArray,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
    ): Set<Int> {
        val seen = HashSet<Int>()
        for (i in xs.indices) {
            if (xs[i] in minX..maxX && ys[i] in minY..maxY) seen.add(i)
        }
        return seen
    }

    @Test
    fun randomPointsMatchABruteForceScan() {
        val rnd = Random(1234)
        val n = 5000
        val xs = FloatArray(n) { rnd.nextFloat() * 10_000f - 5_000f }
        val ys = FloatArray(n) { rnd.nextFloat() * 4_000f - 1_000f }
        val grid = SpatialGrid.ofPoints(xs, ys)

        // Tiny windows (a few items), medium windows, and windows bigger than the board.
        repeat(200) { pass ->
            val cx = rnd.nextFloat() * 10_000f - 5_000f
            val cy = rnd.nextFloat() * 4_000f - 1_000f
            val half = when (pass % 4) {
                0 -> 1f
                1 -> 25f
                2 -> 400f
                else -> 20_000f
            }
            val minX = cx - half
            val minY = cy - half
            val maxX = cx + half
            val maxY = cy + half
            // The grid answers per cell, so it may report a point that sits in an
            // overlapping cell but outside the window; the renderer re-tests every
            // hit. Missing a point is the failure that would hide geometry.
            val expected = linearPointHits(xs, ys, minX, minY, maxX, maxY)
            val actual = gridHits(grid, minX, minY, maxX, maxY)
            val missing = expected - actual
            assertTrue("window $minX,$minY .. $maxX,$maxY missed points $missing", missing.isEmpty())
        }
    }

    @Test
    fun aZoomedInWindowReportsAFractionOfTheBoard() {
        // The whole point of the index: cost tracks what is on screen.
        val rnd = Random(4242)
        val n = 20_000
        val xs = FloatArray(n) { rnd.nextFloat() * 10_000f }
        val ys = FloatArray(n) { rnd.nextFloat() * 10_000f }
        val grid = SpatialGrid.ofPoints(xs, ys)
        grid.query(5_000f, 5_000f, 5_050f, 5_050f)
        val reported = grid.queryCount
        val exact = linearPointHits(xs, ys, 5_000f, 5_000f, 5_050f, 5_050f).size
        assertTrue("window reported $reported of $n pins", reported < n / 20)
        assertTrue("window reported $reported but only $exact are inside", reported <= exact * 4 + 16)
    }

    @Test
    fun everyPointIsFoundByAWindowAtItsOwnPosition() {
        val rnd = Random(7)
        val n = 2000
        val xs = FloatArray(n) { rnd.nextFloat() * 999f }
        val ys = FloatArray(n) { rnd.nextFloat() * 999f }
        val grid = SpatialGrid.ofPoints(xs, ys)
        for (i in 0 until n) {
            val hits = gridHits(grid, xs[i], ys[i], xs[i], ys[i])
            assertTrue("point $i at ${xs[i]},${ys[i]} not reported by its own position", i in hits)
        }
    }

    @Test
    fun boxesSpanningSeveralCellsAreReportedOnceAndNotMissed() {
        val rnd = Random(99)
        val n = 800
        val minXs = FloatArray(n)
        val minYs = FloatArray(n)
        val maxXs = FloatArray(n)
        val maxYs = FloatArray(n)
        for (i in 0 until n) {
            val x = rnd.nextFloat() * 1000f
            val y = rnd.nextFloat() * 1000f
            minXs[i] = x
            minYs[i] = y
            maxXs[i] = x + rnd.nextFloat() * 60f
            maxYs[i] = y + rnd.nextFloat() * 60f
        }
        val grid = SpatialGrid.ofBoxes(minXs, minYs, maxXs, maxYs)

        repeat(120) { pass ->
            val cx = rnd.nextFloat() * 1000f
            val cy = rnd.nextFloat() * 1000f
            val half = when (pass % 3) {
                0 -> 0.5f
                1 -> 30f
                else -> 600f
            }
            val minX = cx - half
            val minY = cy - half
            val maxX = cx + half
            val maxY = cy + half

            val expected = HashSet<Int>()
            for (i in 0 until n) {
                if (minXs[i] <= maxX && maxXs[i] >= minX && minYs[i] <= maxY && maxYs[i] >= minY) expected.add(i)
            }
            // The grid answers per cell, so it may report a box whose cell overlaps
            // the window but whose box does not. The renderer re-tests every hit, so
            // extra hits are acceptable and missing hits are not.
            val missing = expected - gridHits(grid, minX, minY, maxX, maxY)
            assertTrue("window $minX,$minY .. $maxX,$maxY missed boxes $missing", missing.isEmpty())
        }
    }

    @Test
    fun aBoxCoveringTheWholeBoardStillComesBack() {
        // A box this wide is too big for the grid and lands in the overflow list.
        // It must still be reported, and only for windows that really touch it.
        val xs = FloatArray(400) { it.toFloat() }
        val ys = FloatArray(400) { (it * 3) % 400f }
        val minXs = FloatArray(400) { if (it == 0) 0f else xs[it] }
        val minYs = FloatArray(400) { if (it == 0) 0f else ys[it] }
        val maxXs = FloatArray(400) { if (it == 0) 10_000f else xs[it] + 1f }
        val maxYs = FloatArray(400) { if (it == 0) 10_000f else ys[it] + 1f }
        val grid = SpatialGrid.ofBoxes(minXs, minYs, maxXs, maxYs)

        assertTrue("giant box missing", 0 in gridHits(grid, 5_000f, 5_000f, 5_001f, 5_001f))
        assertTrue("giant box reported far outside itself", 0 !in gridHits(grid, 20_000f, 20_000f, 20_001f, 20_001f))
    }

    @Test
    fun degenerateBoardsDoNotThrowAndStillAnswer() {
        val empty = SpatialGrid.ofPoints(FloatArray(0), FloatArray(0))
        empty.query(0f, 0f, 1f, 1f)
        assertEquals(0, empty.queryCount)

        val single = SpatialGrid.ofPoints(floatArrayOf(5f), floatArrayOf(5f))
        assertTrue(0 in gridHits(single, 5f, 5f, 5f, 5f))
        // A window that misses the only point may still report it: the query is
        // clamped to the border cell, and the caller re-tests. What must never
        // happen is a miss.
        single.query(0f, 0f, 4f, 4f)

        // All items on one point: the extent is zero, so the cell size cannot come from it.
        val pile = SpatialGrid.ofPoints(FloatArray(50) { 3f }, FloatArray(50) { -2f })
        assertEquals(50, gridHits(pile, 3f, -2f, 3f, -2f).size)
        assertEquals(0, gridHits(pile, 4f, 4f, 5f, 5f).size)

        // A NaN coordinate must not poison the index or the query.
        val nan = SpatialGrid.ofBoxes(
            floatArrayOf(Float.NaN, 10f), floatArrayOf(0f, 10f),
            floatArrayOf(Float.NaN, 20f), floatArrayOf(0f, 20f),
        )
        assertTrue(1 in gridHits(nan, 15f, 15f, 15f, 15f))
    }

    @Test
    fun reversedSegmentEndpointsAreHandled() {
        // x2 < x1 and y2 < y1: the box has to be normalised before it is indexed.
        val seg = intArrayOf(100, 100, 0, 0, 500, 500, 400, 400)
        val grid = SpatialGrid.ofSegments(seg)
        val hits = gridHits(grid, 450f, 450f, 460f, 460f)
        assertTrue("segment 1 missing: $hits", 1 in hits)
        assertTrue("segment 0 reported outside its own extent: $hits", 0 !in hits)
    }

    @Test
    fun repeatedQueriesDoNotLeakResultsBetweenWindows() {
        val xs = FloatArray(1000) { it.toFloat() }
        val ys = FloatArray(1000) { it.toFloat() }
        val grid = SpatialGrid.ofPoints(xs, ys)
        val first = gridHits(grid, 0f, 0f, 10f, 10f)
        val second = gridHits(grid, 900f, 900f, 999f, 999f)
        assertTrue(first.isNotEmpty() && second.isNotEmpty())
        assertTrue("windows overlap: $first / $second", first.intersect(second).isEmpty())
        // And the first window still answers identically afterwards.
        assertEquals(first, gridHits(grid, 0f, 0f, 10f, 10f))
    }

    @Test
    fun gridStaysBoundedOnALargeBoard() {
        val n = 50_000
        val xs = FloatArray(n) { (it % 5000).toFloat() }
        val ys = FloatArray(n) { (it / 5000) * 100f }
        val grid = SpatialGrid.ofPoints(xs, ys)
        assertTrue("grid grew to ${grid.cellCount} cells", grid.cellCount <= 65_536)
        assertEquals(n, grid.entryCount)
        // A zoomed-in window must report far less than the whole board.
        grid.query(1000f, 100f, 1010f, 110f)
        assertTrue("window returned ${grid.queryCount} of $n pins", grid.queryCount < n / 10)
    }

    // BoardModel-level index behaviour (CSR groups, the lazy grids, polygon
    // clamping) lives in BoardModelTest so this file stays about the grid itself.
}
