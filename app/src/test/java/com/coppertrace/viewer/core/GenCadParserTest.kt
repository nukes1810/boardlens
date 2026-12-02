package com.coppertrace.viewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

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
