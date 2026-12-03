package com.boardlens.viewer.core

import com.boardlens.viewer.render.Viewport
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * What the pad picker would offer on a real board, at the zooms a phone actually
 * sits at.
 *
 * The thresholds that decide this - a fingertip's radius, and how far apart two pads
 * have to be before they are worth offering separately - are screen-space numbers, so
 * they cannot be judged from a unit test on made-up coordinates. What matters is
 * whether a tap on this corpus at fit zoom produces one answer or six.
 *
 * The first version of this probe is why the separation is twice the fingertip and
 * not a quarter of it. Measured at 16 px it looked reasonable and behaved badly: at
 * fit zoom 97% of taps offered a choice of up to six pads, because a fingertip at fit
 * zoom covers a five millimetre circle of a BGA and every pad in it is separately
 * visible without being separately aimable. At 64 px the picker opens on about 5% of
 * taps, always between two different parts, never more than two deep.
 *
 * This mirrors [com.boardlens.viewer.render.BoardRenderer.pickCandidates] rather
 * than calling it, because the renderer is an object holding android.graphics.Paint
 * and cannot be initialised on the JVM. The px-to-board conversions are the whole of
 * the behaviour being measured, and they are repeated here by hand.
 */
class PadPickProbeTest {

    private val corpus = File("../samples/MS-V388 REV 5.0.cad")

    /** Kept in step with BoardRenderer. */
    private val pickRadiusPx = 26f
    private val pickSepPx = 64f

    @Test
    fun thePickerStaysRareAtBoardLevelAndUsefulUpClose() {
        assumeTrue("corpus file not present", corpus.isFile)
        val board = GenCadParser.parse(corpus.readText(Charsets.ISO_8859_1)).board

        val vp = Viewport()
        vp.canvasWidth = 1080f
        vp.canvasHeight = 2150f
        vp.side = BoardModel.SIDE_BOTH
        vp.centreBoardX = (board.minX + board.maxX) * 0.5f
        vp.centreBoardY = (board.minY + board.maxY) * 0.5f

        val edge = board.edgeBox
        val fitScale = minOf(
            (vp.canvasWidth - 64f) / (edge[2] - edge[0]),
            (vp.canvasHeight - 64f) / (edge[3] - edge[1]),
        )
        val mmPx = 1f / (board.unitsPerMm * fitScale)
        println("pick probe: ${board.pinCount} pins, fit scale $fitScale " +
            "(${"%.1f".format(mmPx)} px per mm at fit), fingertip $pickRadiusPx px, " +
            "separation $pickSepPx px")

        val rnd = Random(3)
        val taps = 1500
        val xs = FloatArray(taps) { board.minX + rnd.nextFloat() * (board.maxX - board.minX) }
        val ys = FloatArray(taps) { board.minY + rnd.nextFloat() * (board.maxY - board.minY) }

        var worstChoiceRate = 0f
        for (pct in intArrayOf(100, 200, 400, 800, 1600, 3200)) {
            vp.scale = fitScale * pct / 100f
            val radiusBoard = pickRadiusPx / vp.scale
            val sepBoard = pickSepPx / vp.scale

            var none = 0
            var multi = 0
            var biggest = 0
            var distinctParts = 0
            for (i in 0 until taps) {
                val got = PadSnap.candidates(
                    board = board,
                    x = xs[i],
                    y = ys[i],
                    radiusBoard = radiusBoard,
                    minSeparationBoard = sepBoard,
                ) { board.pinSide(it) == BoardModel.SIDE_BOTH || board.pinSide(it) == vp.side }
                if (got.isEmpty()) none++ else {
                    if (got.size > 1) multi++
                    biggest = maxOf(biggest, got.size)
                    val parts = HashSet<Int>()
                    for (p in got) parts.add(board.pinComp[p])
                    if (parts.size > 1) distinctParts++
                }
            }
            val hit = taps - none
            val rate = multi.toFloat() / maxOf(hit, 1)
            worstChoiceRate = maxOf(worstChoiceRate, rate)
            println("  $pct%: ${(hit * 100 / taps)}% of taps land on a pad; of those " +
                "${(1 - rate) * 100}% are one pad, $multi offer a choice " +
                "($distinctParts across different parts), biggest $biggest, " +
                "radius ${"%.2f".format(radiusBoard)} units, sep ${"%.2f".format(sepBoard)}")
        }

        // The one thing that makes this feature worse than nothing: a card that
        // opens on most taps. Everything else about the picker is taste.
        assertTrue("the picker must stay the exception, it opened on " +
            "${"%.0f".format(worstChoiceRate * 100)}% of taps at the worst zoom",
            worstChoiceRate < 0.15f)
    }

    /**
     * Where on a real card a tap does produce a choice, in device screen pixels.
     *
     * The picker is the kind of feature that is invisible when it works and obvious
     * when it does not, so it has to be driven on the phone; this says where to put
     * the finger. The viewport is rebuilt here with the phone's own fit() inputs -
     * 1080 px wide canvas, the control column held back on the right, 24 px of
     * padding - which reproduces the 0.0978 px/unit the phone reports at Fit.
     */
    @Test
    fun whereATapProducesAChoice() {
        assumeTrue("corpus file not present", corpus.isFile)
        val board = GenCadParser.parse(corpus.readText(Charsets.ISO_8859_1)).board

        val canvasW = 1080f
        val canvasH = 1850f
        val canvasTop = 300f
        val rightInset = 147f

        val vp = Viewport()
        vp.canvasWidth = canvasW
        vp.canvasHeight = canvasH
        vp.side = BoardModel.SIDE_BOTH
        val edge = board.edgeBox
        val span = maxOf(edge[2] - edge[0], edge[3] - edge[1])
        vp.fit(
            edge[0], edge[1], edge[2], edge[3],
            margin = minOf(board.maxPadReach, span * 0.04f),
            rightInset = rightInset,
        )
        println("tap targets: scale ${vp.scale} px/unit, centre " +
            "${vp.centreBoardX},${vp.centreBoardY}")

        // A grid across the card, not random taps: the same points are found every
        // run, so a phone test can be repeated after a change.
        val found = ArrayList<Triple<Float, Float, IntArray>>()
        val steps = 260
        for (i in 0..steps) {
            val bx = edge[0] + (edge[2] - edge[0]) * i / steps
            for (j in 0..steps) {
                val by = edge[1] + (edge[3] - edge[1]) * j / steps
                val got = PadSnap.candidates(
                    board = board,
                    x = bx,
                    y = by,
                    radiusBoard = pickRadiusPx / vp.scale,
                    minSeparationBoard = pickSepPx / vp.scale,
                ) { board.pinSide(it) == BoardModel.SIDE_BOTH || board.pinSide(it) == vp.side }
                if (got.size > 1) found.add(Triple(bx, by, got))
            }
        }
        println("grid found ${found.size} choice points")

        // Prefer the ones whose two pads are furthest apart: those rings are the
        // easiest to see on a phone screen and the least sensitive to a few pixels
        // of error in where the canvas starts.
        val ranked = found.sortedByDescending { (bx, by, got) ->
            val a = got[0]
            val b = got[1]
            (board.pinX[a] - board.pinX[b]) * (board.pinX[a] - board.pinX[b]) +
                (board.pinY[a] - board.pinY[b]) * (board.pinY[a] - board.pinY[b])
        }
        for (t in ranked.take(12)) {
            val (bx, by, got) = t
            val sx = vp.boardToScreenX(bx, by)
            val sy = vp.boardToScreenY(bx, by)
            val parts = got.map { board.compName(board.pinComp[it]) to board.netName(board.pinNet[it]) }
            println("  tap screen ${"%.0f".format(sx)},${"%.0f".format(canvasTop + sy)} " +
                "board ${"%.0f".format(bx)},${"%.0f".format(by)} -> $parts")
        }
    }
}
