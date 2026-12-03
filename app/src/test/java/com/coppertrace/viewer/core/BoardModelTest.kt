package com.coppertrace.viewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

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

    /**
     * GenCAD gives a footprint a placement origin and offsets its pins from it, and
     * the origin is where the designator goes. That is only sensible while the
     * origin is inside the part, and three kinds of part break it: a card-edge
     * connector placed on the card edge rather than on its pads (CN5001, 6.7 mm
     * outside itself), a scattered mechanical group placed wherever the exporter
     * felt like (MEC3, at 0,0 with pads over the whole card), and a silkscreen
     * object with no pads at all (LOGO6). The name has to end up on the part.
     */
    @Test
    fun labelAnchorAlwaysEndsUpOnThePart() {
        val scattered = BoardModel.FLAG_COMP_SCATTERED
        val model = boardWith(
            comp = intArrayOf(0, 0, 0, 1, 1, 3),
            net = IntArray(6),
            components = 4,
            compFlags = intArrayOf(scattered, 0, 0, scattered),
            compCenterX = floatArrayOf(0f, 50f, 10f, -400f),
            compCenterY = floatArrayOf(0f, 60f, -900f, 700f),
            compMinX = floatArrayOf(-1392f, 40f, 263f, -100f),
            compMinY = floatArrayOf(243f, 50f, -182f, 100f),
            compMaxX = floatArrayOf(6929f, 60f, 3608f, 100f),
            compMaxY = floatArrayOf(5630f, 70f, 0f, 300f),
            // pinX/pinY are the pin index by default, so the pads of part 0 are at
            // (0,0), (1,1) and (2,2) and the biggest of them is the one at (1,1).
            pinDiameter = floatArrayOf(10f, 900f, 20f, 5f, 5f, 3f),
        )

        // Part 0: scattered, placed at the board origin, pads all over the card.
        // Anchored on the biggest pad, which is its main physical feature.
        assertEquals(1f, model.compLabelX(0), 0f)
        assertEquals(1f, model.compLabelY(0), 0f)

        // Part 1: an ordinary footprint placed inside itself, so it does not move.
        assertEquals(50f, model.compLabelX(1), 0f)
        assertEquals(60f, model.compLabelY(1), 0f)

        // Part 2: a card-edge connector whose origin is 900 units below its pads.
        // Its middle, not a single finger.
        assertEquals((263f + 3608f) / 2f, model.compLabelX(2), 0f)
        assertEquals(-91f, model.compLabelY(2), 0f)

        // Part 3: scattered and with a pad, but the origin is outside the box, so
        // the biggest pad wins even though the part is not spread wide.
        assertEquals(5f, model.compLabelX(3), 0f)
        assertEquals(5f, model.compLabelY(3), 0f)

        // Out of range asks do not throw; the UI asks for stale indices.
        assertEquals(0f, model.compLabelX(-1), 0f)
        assertEquals(0f, model.compLabelY(999), 0f)
    }

    /** A part with no pads at all falls back to the middle of its own box. */
    @Test
    fun padlessPartIsLabelledAtTheMiddleOfItsBox() {
        val model = boardWith(
            comp = intArrayOf(0, 0),
            net = intArrayOf(0, 0),
            components = 2,
            compFlags = intArrayOf(0, BoardModel.FLAG_COMP_SCATTERED),
            compCenterX = floatArrayOf(-4000f, -4000f),
            compCenterY = floatArrayOf(-4000f, -4000f),
            compMinX = floatArrayOf(-100f, -100f),
            compMinY = floatArrayOf(100f, 100f),
            compMaxX = floatArrayOf(100f, 100f),
            compMaxY = floatArrayOf(300f, 300f),
        )
        for (c in 0 until model.componentCount) {
            assertEquals(0f, model.compLabelX(c), 0f)
            assertEquals(200f, model.compLabelY(c), 0f)
        }
    }

    /**
     * The ratsnest has to be a minimum spanning tree, not a chain through the net
     * in file order. GenCAD lists a net's pads in whatever order the file walks
     * them, with the vias at the end, so a chain draws lines back and forth across
     * the card - which is what this did before it was a tree.
     */
    @Test
    fun ratsnestIsAMinimumSpanningTreeNotAChainInFileOrder() {
        // Four pads in a line, listed out of order: a chain through the file costs
        // 100 + 99 + 1, the tree costs 1 + 1 + 98.
        val model = boardWith(
            comp = IntArray(4),
            net = IntArray(4),
            pinX = floatArrayOf(0f, 100f, 1f, 2f),
            pinY = floatArrayOf(0f, 0f, 0f, 0f),
        )
        val edges = model.netWebEdges(0)
        assertEquals("three edges for four pads", 6, edges.size)
        assertEquals("total wire length", 100f, webLength(model, edges), 0.01f)

        // Every pad is reached, and the edges are global pin indices rather than
        // positions in the net's own list.
        val reached = HashSet<Int>()
        for (i in edges.indices step 2) {
            assertTrue("pin ${edges[i]} out of range", edges[i] in 0 until model.pinCount)
            assertTrue("pin ${edges[i + 1]} out of range", edges[i + 1] in 0 until model.pinCount)
            reached.add(edges[i])
            reached.add(edges[i + 1])
        }
        assertEquals((0 until model.pinCount).toSet(), reached)

        // A square: any three sides, so the total is three edges of ten.
        val square = boardWith(
            comp = IntArray(4),
            net = IntArray(4),
            pinX = floatArrayOf(0f, 10f, 10f, 0f),
            pinY = floatArrayOf(0f, 0f, 10f, 10f),
        )
        assertEquals(6, square.netWebEdges(0).size)
        assertEquals(30f, webLength(square, square.netWebEdges(0)), 0.01f)

        // One pad has nothing to connect, and out of range asks answer empty rather
        // than throwing: the renderer asks for whatever index a stale tap produced.
        assertEquals(0, boardWith(comp = intArrayOf(0), net = intArrayOf(0)).netWebEdges(0).size)
        assertEquals(0, model.netWebEdges(-1).size)
        assertEquals(0, model.netWebEdges(99).size)
    }

    /**
     * A ground net on a GPU board runs to sixteen thousand pads. A tree over that
     * is a quarter of a second and a solid haze of lines, so those nets get no
     * ratsnest at all and the renderer draws nothing rather than freezing.
     */
    @Test
    fun ratsnestStopsAtNetsTooWideToRead() {
        val wide = 512
        val model = boardWith(
            comp = IntArray(wide + 1),
            net = IntArray(wide + 1),
            pinX = FloatArray(wide + 1) { it.toFloat() },
            pinY = FloatArray(wide + 1) { (it % 37).toFloat() },
        )
        // The cap itself is still served: 511 edges for 512 pads.
        val atCap = boardWith(
            comp = IntArray(wide),
            net = IntArray(wide),
            pinX = FloatArray(wide) { it.toFloat() },
            pinY = FloatArray(wide) { (it % 37).toFloat() },
        )
        assertEquals(wide - 1, atCap.netWebEdges(0).size / 2)
        assertEquals(0, model.netWebEdges(0).size)

        // Asking twice must not recompute: the renderer asks once per frame.
        val first = atCap.netWebEdges(0)
        assertTrue("cached", first === atCap.netWebEdges(0))
    }

    /** Total board-space length of a ratsnest edge list. */
    private fun webLength(model: BoardModel, edges: IntArray): Float {
        var total = 0f
        for (i in edges.indices step 2) {
            val a = edges[i]
            val b = edges[i + 1]
            total += hypot(
                (model.pinX[b] - model.pinX[a]).toDouble(),
                (model.pinY[b] - model.pinY[a]).toDouble(),
            ).toFloat()
        }
        return total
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
        compCenterX: FloatArray = FloatArray(components),
        compCenterY: FloatArray = FloatArray(components),
        compMinX: FloatArray = FloatArray(components),
        compMinY: FloatArray = FloatArray(components),
        compMaxX: FloatArray = FloatArray(components),
        compMaxY: FloatArray = FloatArray(components),
        pinDiameter: FloatArray = FloatArray(comp.size) { 1f },
        pinX: FloatArray = FloatArray(comp.size) { it.toFloat() },
        pinY: FloatArray = FloatArray(comp.size) { it.toFloat() },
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
            compCenterX = compCenterX,
            compCenterY = compCenterY,
            compExpanse = FloatArray(components),
            compPoly = compPoly,
            compPolyOffset = compPolyOffset,
            compHullCount = compHullCount,
            compMinX = compMinX,
            compMinY = compMinY,
            compMaxX = compMaxX,
            compMaxY = compMaxY,
            pinCount = pins,
            pinComp = comp,
            pinNet = net,
            pinNumber = IntArray(pins),
            pinName = IntArray(pins),
            pinFlags = IntArray(pins),
            pinX = pinX,
            pinY = pinY,
            pinDiameter = pinDiameter,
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
