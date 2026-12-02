package com.coppertrace.viewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BoardModel is the shape every renderer and UI path reads, and most of its
 * tables are filled straight from a file that may be corrupt. These tests pin the
 * invariants the hot paths rely on: complete grouping, complete grids, and no
 * accessor that can hand out an index past the end of an array.
 */
class BoardModelTest {

    @Test
    fun csrRangesCoverEveryPinExactlyOnce() {
        // The highlight pass walks compPinIndex / netPinIndex instead of scanning
        // all pins, so those groups have to be complete and disjoint. Negative
        // owners are what a malformed file produces and must simply be dropped.
        val comp = intArrayOf(0, 0, 1, 5, 5, 5, -1, 3)
        val net = intArrayOf(2, 0, 0, 1, 1, 2, 1, -3)
        val model = boardWith(comp, net)

        val totalComp = (0 until model.componentCount).sumOf { model.compPinRange(it).count() }
        assertEquals(comp.count { it in 0 until model.componentCount }, totalComp)
        val totalNet = (0 until model.netCount).sumOf { model.netPinRange(it).count() }
        assertEquals(net.count { it in 0 until model.netCount }, totalNet)

        val seen = HashSet<Int>()
        for (c in 0 until model.componentCount) {
            for (k in model.compPinRange(c)) {
                val p = model.compPinIndex[k]
                assertTrue("pin $p listed twice for component $c", seen.add(p))
                assertEquals(c, model.pinComp[p])
            }
        }
        assertEquals(comp.count { it in 0 until model.componentCount }, seen.size)

        // Out of range groups answer empty rather than throwing: the UI asks for
        // whatever index a stale tap produced.
        assertEquals(0, model.compPinRange(-1).count())
        assertEquals(0, model.compPinRange(model.componentCount).count())
        assertEquals(0, model.netPinRange(-1).count())
        assertEquals(0, model.netPinRange(model.netCount).count())
    }

    @Test
    fun boardGridsCoverEveryPin() {
        val model = boardWith(intArrayOf(0, 0, 1, 2, 2, 2), intArrayOf(0, 0, 1, 1, 2, 2))
        val hits = gridHits(model.pinGrid, -1e30f, -1e30f, 1e30f, 1e30f)
        assertEquals((0 until model.pinCount).toSet(), hits)
    }

    @Test
    fun emptyBoardHasEmptyGrids() {
        val model = boardWith(IntArray(0), IntArray(0), components = 0, nets = 0)
        model.pinGrid.query(-1e30f, -1e30f, 1e30f, 1e30f)
        assertEquals(0, model.pinGrid.queryCount)
        model.componentGrid.query(-1e30f, -1e30f, 1e30f, 1e30f)
        assertEquals(0, model.componentGrid.queryCount)
        model.outlineGrid.query(-1e30f, -1e30f, 1e30f, 1e30f)
        assertEquals(0, model.outlineGrid.queryCount)
    }

    @Test
    fun polygonVertexCountNeverRunsPastThePolygonArray() {
        // comp_hull_count is copied out of the file. A part that claims more
        // vertices than the decoder stored used to make the renderer read past the
        // end of compPoly; the renderer only checks `vertexCount >= 3`, so the
        // clamp has to happen here.
        val poly = FloatArray(8 * 2 + 4 * 2) { it.toFloat() }
        val model = boardWith(
            comp = intArrayOf(0, 1, 2),
            net = intArrayOf(0, 0, 0),
            compPoly = poly,
            compPolyOffset = intArrayOf(0, 8, 12),
            compHullCount = intArrayOf(4, 9_999, 4),
            compFlags = IntArray(3) {
                BoardModel.FLAG_COMP_HAS_OUTLINE or BoardModel.FLAG_COMP_HAS_HULL
            },
        )

        // A hull with room to spare is passed through untouched.
        assertEquals(4, model.polygonVertices(0))
        // Component 1 starts at float 16 of a 24-float array: only 4 vertices fit,
        // so the 9999 from the file is clamped rather than trusted.
        assertEquals(4, model.polygonVertices(1))
        // Component 2 is honest about its count but still does not fit; the
        // renderer skips anything under three vertices.
        assertEquals(2, model.polygonVertices(2))
        for (c in 0 until model.componentCount) {
            val start = model.polygonStart(c)
            assertTrue(
                "component $c reads floats $start..${start + model.polygonVertices(c) * 2} of ${poly.size}",
                start + model.polygonVertices(c) * 2 <= poly.size,
            )
        }

        // An offset past the end of the array must clamp to nothing drawable.
        val beyond = boardWith(
            comp = intArrayOf(0),
            net = intArrayOf(0),
            compPoly = FloatArray(4),
            compPolyOffset = intArrayOf(4_000),
            compHullCount = intArrayOf(4_000),
            compFlags = intArrayOf(BoardModel.FLAG_COMP_HAS_OUTLINE or BoardModel.FLAG_COMP_HAS_HULL),
        )
        assertEquals(0, beyond.polygonVertices(0))

        // No hull: the four-point box is used, and it too has to fit.
        val boxOnly = boardWith(
            comp = intArrayOf(0, 1),
            net = intArrayOf(0, 0),
            compPoly = FloatArray(8),
            compPolyOffset = intArrayOf(0, 8),
            compHullCount = intArrayOf(0, 0),
            compFlags = intArrayOf(BoardModel.FLAG_COMP_HAS_OUTLINE, BoardModel.FLAG_COMP_HAS_OUTLINE),
        )
        assertEquals(4, boxOnly.polygonVertices(0))
        assertEquals(0, boxOnly.polygonVertices(1))
    }

    /** Everything the grid reports for a window, as a set. */
    private fun gridHits(grid: SpatialGrid, minX: Float, minY: Float, maxX: Float, maxY: Float): Set<Int> {
        val hits = grid.query(minX, minY, maxX, maxY)
        val seen = HashSet<Int>(grid.queryCount)
        for (i in 0 until grid.queryCount) seen.add(hits[i])
        return seen
    }

    /** Smallest BoardModel that satisfies the constructor. */
    private fun boardWith(
        comp: IntArray,
        net: IntArray,
        components: Int = maxOf(1, (comp.maxOrNull() ?: -1) + 1),
        nets: Int = maxOf(1, (net.maxOrNull() ?: -1) + 1),
        compPoly: FloatArray = FloatArray(0),
        compPolyOffset: IntArray = IntArray(components),
        compHullCount: IntArray = IntArray(components),
        compFlags: IntArray = IntArray(components),
    ): BoardModel {
        val pins = comp.size
        return BoardModel(
            formatName = "test",
            unitsPerMm = 1f,
            minX = 0, minY = 0, maxX = 100, maxY = 100,
            componentCount = components,
            compName = IntArray(components),
            compMfg = IntArray(components),
            compPinCount = IntArray(components),
            compType = IntArray(components),
            compFlags = compFlags,
            compCenterX = FloatArray(components),
            compCenterY = FloatArray(components),
            compExpanse = FloatArray(components),
            compPoly = compPoly,
            compPolyOffset = compPolyOffset,
            compHullCount = compHullCount,
            compMinX = FloatArray(components),
            compMinY = FloatArray(components),
            compMaxX = FloatArray(components),
            compMaxY = FloatArray(components),
            pinCount = pins,
            pinComp = comp,
            pinNet = net,
            pinNumber = IntArray(pins),
            pinName = IntArray(pins),
            pinFlags = IntArray(pins),
            pinX = FloatArray(pins) { it.toFloat() },
            pinY = FloatArray(pins) { it.toFloat() },
            pinDiameter = FloatArray(pins) { 1f },
            netCount = nets,
            netName = IntArray(nets),
            netNumber = IntArray(nets),
            netPinCount = IntArray(nets),
            netFlags = IntArray(nets),
            outlinePoints = IntArray(0),
            outlineSegments = IntArray(0),
            strings = arrayOf(""),
        )
    }
}
