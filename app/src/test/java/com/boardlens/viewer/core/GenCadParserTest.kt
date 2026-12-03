package com.boardlens.viewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.hypot

/**
 * Parses a real CAMCAD board and checks what the reader kept.
 *
 * This is the test that matters for the copper work: the vendored reader produced
 * a board with components and no traces, so a unit test that only checked the
 * component count would have passed either way. The corpus file is not checked
 * into the repo, so the test skips when it is absent.
 */
class GenCadParserTest {

    private val corpus = File("../samples/MS-V388 REV 5.0.cad")

    @Test
    fun realBoardKeepsItsCopper() {
        assumeTrue("corpus file not present", corpus.isFile)
        val text = corpus.readText(Charsets.ISO_8859_1)
        val startedAt = System.nanoTime()
        val result = GenCadParser.parse(text)
        val ms = (System.nanoTime() - startedAt) / 1_000_000L
        val board = result.board
        val copper = result.copper

        println("GenCAD parse: $ms ms (scan ${result.scanMillis}, build ${result.buildMillis}), " +
            "${board.componentCount} comps, ${board.pinCount} pins, " +
            "${board.netCount} nets, ${copper.trackCount} tracks, " +
            "${board.outlineSegments.size / 4} edge segments, " +
            "board ${(board.maxX - board.minX) * board.unitsPerMm} x " +
            "${(board.maxY - board.minY) * board.unitsPerMm} mm")
        assertEquals("tokens that were not numbers", 0L, result.numFailures)
        // $ROUTES refers to $TRACKS entries by name and those names are not
        // contiguous, so an unresolved reference means the lookup is wrong and
        // some traces are being drawn at a made-up width.
        assertEquals("unresolved TRACK widths", 0L, result.unresolvedTrackWidths)

        // Profiled from the file itself with tools/gencad_probe.py. The component
        // count is after dedupe and includes the two dummy parts, so it is lower
        // than the 3838 COMPONENT lines in the file: 22 placements are exact
        // duplicates of an earlier part (same shape, same place, same side).
        assertEquals("components: got ${board.componentCount}", 3817, board.componentCount)
        // 16964 NODE entries, minus the 46 pins of the 23 duplicate placements.
        assertEquals("placed pins: got ${board.pinCount - board.nailCount()}",
            16918, board.pinCount - board.nailCount())
        // Total pins matches the golden master the vendored reader produced.
        assertEquals("total pins: got ${board.pinCount}", 27836, board.pinCount)
        assertTrue("nets: got ${board.netCount}", board.netCount >= 3000)

        // The whole point: 168k routed segments, which the old reader dropped.
        assertTrue("copper segments", copper.trackCount > 160_000)
        assertTrue("layers", copper.layerCount >= 2)
        assertTrue("vias", board.pinCount > 16964)

        // Board is 212.9 x 113.0 mm once the mounting tabs in $BOARD are counted;
        // unitsPerMm is millimetres per unit, and everything here is mil.
        val wMm = (board.maxX - board.minX) * board.unitsPerMm
        val hMm = (board.maxY - board.minY) * board.unitsPerMm
        assertTrue("board width $wMm mm", wMm in 211.0..214.0)
        assertTrue("board height $hMm mm", hMm in 112.0..114.0)

        // Nothing absurd may reach the renderer: a single bad coordinate makes the
        // viewport fit zoom to nothing.
        for (i in 0 until board.pinCount) {
            assertTrue("pin $i off board", board.pinX[i] >= board.minX - 1 && board.pinX[i] <= board.maxX + 1)
            assertTrue("pin $i y", board.pinY[i] >= board.minY - 1 && board.pinY[i] <= board.maxY + 1)
        }
        for (i in 0 until copper.trackCount) {
            assertTrue("track $i", copper.trackX1[i] in board.minX - 1..board.maxX + 1)
            assertTrue("track width", copper.trackWidth[i] > 0f)
        }
        for (c in 0 until board.componentCount) {
            val vertices = board.polygonVertices(c)
            if (board.compHasOutline(c) && !board.compDummy(c)) {
                assertTrue("component $c has no outline", vertices >= 3)
            }
            // The parser's count table and the CSR table the inspector's pad list
            // is built from must agree for every component, dummies included: the
            // two dummy parts own every via and test point, and a stale zero made
            // the card say "0 pins" above a list of six GND pads.
            val r = board.compPinRange(c)
            assertEquals(
                "component $c (${board.compName(c)}): compPinCount says " +
                    "${board.compPinCount[c]}, the pin table says ${r.last - r.first + 1}",
                r.last - r.first + 1,
                board.compPinCount[c],
            )
        }
    }

    /** Pins that are not owned by a real component: vias and test points. */
    private fun BoardModel.nailCount(): Int {
        var n = 0
        for (i in 0 until pinCount) if (pinFromDummyComponent(i)) n++
        return n
    }

    /**
     * The `$PADS` outline has to survive into the model, and the radius the
     * inspector and hit-testing use has to agree with it. Before this existed
     * every pad was a circle of its largest extent, which put a 48 mm disc on the
     * board where a 1900 x 55 mil bracket tab should have been.
     */
    @Test
    fun padOutlinesAreReal() {
        assumeTrue("corpus file not present", corpus.isFile)
        val board = GenCadParser.parse(corpus.readText(Charsets.ISO_8859_1)).board

        var rect = 0
        for (i in 0 until board.pinCount) {
            if (board.pinPadRect(i)) rect++
            if (i >= board.pinPadW.size || board.pinPadW[i] <= 0f) continue
            val w = board.pinPadW[i]
            val h = board.pinPadH[i]
            assertTrue(
                "pin $i pad $w x $h disagrees with its radius ${board.pinDiameter[i]}",
                kotlin.math.abs(maxOf(w, h) * 0.5f - board.pinDiameter[i]) < 0.01f,
            )
        }
        assertTrue("no rectangular pads at all in $corpus", rect > 0)
        println("pad outlines: $rect of ${board.pinCount} pins are non-round, " +
            "largest reach ${String.format("%.0f", board.maxPadReach)} mil")

        // MEC3 is the board's bracket footprint: its pins span about 8000 mil and
        // one of them is that 1900 x 55 mil tab. Drawing the tab as a circle used
        // to inflate the part box by 3600 mil in every direction.
        var mec = -1
        for (c in 0 until board.componentCount) if (board.compName(c) == "MEC3") mec = c
        assumeTrue("MEC3 not in this board", mec >= 0)
        val width = board.compMaxX[mec] - board.compMinX[mec]
        assertTrue("MEC3 box is $width mil wide: pad outlines are being drawn as circles",
            width < 9500f)
    }

    /**
     * The polygon block is `[4 box vertices][hull vertices]` and `compPolyOffset`
     * is a FLOAT index into `compPoly`, which is what [BoardModel.polygonStart]
     * assumes when it skips the box. The GenCAD reader used to write a vertex
     * index instead, so every part drew its hull four vertices late: its own tail
     * plus the next part's head. On the MS-V388 that turned 3815 footprints into
     * board-spanning scribbles, and only 3 parts should ever be that big.
     */
    @Test
    fun componentPolygonsStayInsideTheirOwnPart() {
        assumeTrue("corpus file not present", corpus.isFile)
        val b = GenCadParser.parse(corpus.readText(Charsets.ISO_8859_1)).board

        val boardArea = (b.maxX - b.minX).toDouble() * (b.maxY - b.minY)
        var giant = 0
        for (c in 0 until b.componentCount) {
            if (b.compDummy(c)) continue
            val off = b.compPolyOffset[c]
            assertTrue("component $c (${b.compName(c)}) has no room for its box", off + 8 <= b.compPoly.size)

            // The box at the head of the block has to be the part's own bbox, or
            // the offset is being counted in the wrong units.
            assertEquals("component $c box minX", b.compMinX[c], b.compPoly[off], 0.5f)
            assertEquals("component $c box minY", b.compMinY[c], b.compPoly[off + 1], 0.5f)
            assertEquals("component $c box maxX", b.compMaxX[c], b.compPoly[off + 4], 0.5f)
            assertEquals("component $c box maxY", b.compMaxY[c], b.compPoly[off + 5], 0.5f)

            val start = b.polygonStart(c)
            val n = b.polygonVertices(c)
            assertTrue("component $c (${b.compName(c)}) reads past compPoly", start + n * 2 <= b.compPoly.size)
            for (v in 0 until n) {
                val x = b.compPoly[start + v * 2]
                val y = b.compPoly[start + v * 2 + 1]
                // A hull vertex from another part is the exact signature of the
                // float/vertex mix-up, and it always lands outside this part.
                assertTrue(
                    "component ${b.compName(c)} hull vertex $v ($x,$y) outside its own " +
                        "box ${b.compMinX[c]},${b.compMinY[c]} .. ${b.compMaxX[c]},${b.compMaxY[c]}",
                    x >= b.compMinX[c] - 1f && x <= b.compMaxX[c] + 1f &&
                        y >= b.compMinY[c] - 1f && y <= b.compMaxY[c] + 1f,
                )
            }
            val area = polygonArea(b.compPoly, start, n)
            if (area > 0.01 * boardArea) giant++
        }
        // MEC3 (the bracket), G1 (the 3328-ball GPU) and CN5001 (the finger
        // connector) are the only parts on this board that cover over 1% of it.
        assertTrue("$giant part outlines cover more than 1% of the board", giant <= 5)
    }

    /**
     * `$BOARD` is not only the board edge. On the MS-V388 the section is 17,257
     * segments and 83 of them are the card's outline; the rest is copper-pour and
     * keepout artwork that CAMCAD writes into the same section, 40% of it landing
     * exactly on a `$ROUTES` track. Stroking all of it at one weight is what made
     * the board edge look scattered over the design, so the reader keeps the
     * boundary at the head of the array and says where it stops.
     */
    @Test
    fun boardEdgeIsSeparatedFromInteriorArtwork() {
        assumeTrue("corpus file not present", corpus.isFile)
        val b = GenCadParser.parse(corpus.readText(Charsets.ISO_8859_1)).board
        val total = b.outlineSegments.size / 4
        assertTrue("no outline segments at all", total > 0)
        assertTrue("edge count ${b.outlineEdgeCount} outside 1 until $total",
            b.outlineEdgeCount in 1 until total)
        assertTrue("edge is ${b.outlineEdgeCount} of $total segments: not a boundary",
            b.outlineEdgeCount * 20 < total)

        // The boundary has to be a closed ring: long enough to go round the board,
        // and reaching all four sides of the section it came from.
        var length = 0.0
        var minX = Int.MAX_VALUE; var minY = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE; var maxY = Int.MIN_VALUE
        var edgeMinX = Int.MAX_VALUE; var edgeMinY = Int.MAX_VALUE
        var edgeMaxX = Int.MIN_VALUE; var edgeMaxY = Int.MIN_VALUE
        for (i in 0 until total) {
            val o = i * 4
            for (q in 0..1) {
                val x = b.outlineSegments[o + q * 2]
                val y = b.outlineSegments[o + q * 2 + 1]
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (i < b.outlineEdgeCount) {
                    if (x < edgeMinX) edgeMinX = x
                    if (x > edgeMaxX) edgeMaxX = x
                    if (y < edgeMinY) edgeMinY = y
                    if (y > edgeMaxY) edgeMaxY = y
                }
            }
            if (i < b.outlineEdgeCount) {
                length += hypot(
                    (b.outlineSegments[o + 2] - b.outlineSegments[o]).toFloat(),
                    (b.outlineSegments[o + 3] - b.outlineSegments[o + 1]).toFloat(),
                )
            }
        }
        val perimeter = 2.0 * ((maxX - minX) + (maxY - minY))
        assertTrue("edge length %.0f vs section perimeter %.0f".format(Locale.US, length, perimeter),
            length >= 0.6 * perimeter)
        val tolX = (maxX - minX) / 100; val tolY = (maxY - minY) / 100
        assertTrue("edge $edgeMinX,$edgeMinY .. $edgeMaxX,$edgeMaxY does not cover $minX,$minY .. $maxX,$maxY",
            edgeMinX <= minX + tolX && edgeMaxX >= maxX - tolX &&
                edgeMinY <= minY + tolY && edgeMaxY >= maxY - tolY)
        println("board edge: ${b.outlineEdgeCount} of $total segments, " +
            "%.0f mm round".format(Locale.US, length * b.unitsPerMm))
    }

    /**
     * A "component" whose pads are scattered over the board - a mounting bracket -
     * has a convex hull that is a wedge across the whole design, not a footprint.
     * MEC3's covers 101.6% of this board and buries it, so the reader flags those
     * parts and the renderer draws their pads without the hull.
     */
    @Test
    fun scatteredMechanicalPartsAreFlagged() {
        assumeTrue("corpus file not present", corpus.isFile)
        val b = GenCadParser.parse(corpus.readText(Charsets.ISO_8859_1)).board
        val flagged = (0 until b.componentCount).filter { b.compScattered(it) }
        assertEquals("parts flagged as mechanical groups", listOf("MEC3"), flagged.map { b.compName(it) })
        for (c in flagged) {
            assertTrue("${b.compName(c)} lost its pads", b.compPinCount[c] > 0)
            assertTrue("${b.compName(c)} is not selectable as a part", !b.compDummy(c))
        }
        // Nothing that is left drawn may cover a quarter of the board either.
        val boardArea = (b.maxX - b.minX).toDouble() * (b.maxY - b.minY)
        for (c in 0 until b.componentCount) {
            if (b.compDummy(c) || b.compScattered(c)) continue
            val area = polygonArea(b.compPoly, b.polygonStart(c), b.polygonVertices(c))
            assertTrue(
                "${b.compName(c)} outline covers %.1f%% of the board".format(
                    Locale.US, 100.0 * area / boardArea
                ),
                area <= 0.25 * boardArea,
            )
        }
    }

    /** Shoelace area of the polygon `poly[start until start + n*2]`, in square units. */
    private fun polygonArea(poly: FloatArray, start: Int, n: Int): Double {
        if (n < 3) return 0.0
        var a = 0.0
        for (i in 0 until n) {
            val j = (i + 1) % n
            a += poly[start + i * 2] * poly[start + j * 2 + 1] - poly[start + j * 2] * poly[start + i * 2 + 1]
        }
        return kotlin.math.abs(a) * 0.5
    }

    /**
     * The bounding box has to be the union of what is actually drawn, or Fit
     * shows a board that is not there: too wide and the design shrinks into a
     * corner, too tight and the edges are cut off. This caught nothing at the
     * time and will catch the day a stray `$ROUTES` point lands a metre off the
     * board.
     */
    @Test
    fun bboxIsTheUnionOfWhatIsDrawn() {
        assumeTrue("corpus file not present", corpus.isFile)
        val r = GenCadParser.parse(corpus.readText(Charsets.ISO_8859_1))
        val b = r.board
        val c = r.copper

        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE
        var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        fun grow(x: Number, y: Number) {
            val fx = x.toFloat(); val fy = y.toFloat()
            if (fx < x0) x0 = fx; if (fx > x1) x1 = fx
            if (fy < y0) y0 = fy; if (fy > y1) y1 = fy
        }

        for (i in 0 until b.pinCount) grow(b.pinX[i], b.pinY[i])
        val pinBox = x0 to x1
        for (i in 0 until c.trackCount) {
            grow(c.trackX1[i], c.trackY1[i]); grow(c.trackX2[i], c.trackY2[i])
        }
        // outlineSegments is packed x1,y1,x2,y2.
        for (i in b.outlineSegments.indices step 4) {
            grow(b.outlineSegments[i], b.outlineSegments[i + 1])
            grow(b.outlineSegments[i + 2], b.outlineSegments[i + 3])
        }
        println(String.format("bbox  model x %d..%d y %d..%d   pins x %.0f..%.0f   all x %.0f..%.0f y %.0f..%.0f",
            b.minX, b.maxX, b.minY, b.maxY, pinBox.first, pinBox.second, x0, x1, y0, y1))

        assertEquals("model minX is not the left-most drawn point", x0, b.minX.toFloat(), 1f)
        assertEquals("model maxX is not the right-most drawn point", x1, b.maxX.toFloat(), 1f)
        assertEquals("model minY is not the top-most drawn point", y0, b.minY.toFloat(), 1f)
        assertEquals("model maxY is not the bottom-most drawn point", y1, b.maxY.toFloat(), 1f)
    }
}
