package com.boardlens.viewer.core

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * The snapping rule against a real board.
 *
 * The property being checked is the one a user feels: a tap that lands inside a
 * pad must find a pad, and it must find the one whose centre is nearest. A board
 * this dense has pads sitting on top of each other, so "the same pin" is too
 * strong an expectation - "a pad, and the nearest one" is what the tool promises.
 */
class PadSnapCorpusTest {

    private val corpus = File("../samples/MS-V388 REV 5.0.cad")

    @Test
    fun aTapInsideAPadAlwaysFindsAPad() {
        assumeTrue("corpus file not present", corpus.isFile)
        val board = GenCadParser.parse(corpus.readText(Charsets.ISO_8859_1)).board

        val rnd = Random(7)
        var checked = 0
        var free = 0
        var notNearest = 0
        val startedAt = System.nanoTime()

        while (checked < 4000) {
            val p = rnd.nextInt(board.pinCount)
            val ang = rnd.nextFloat() * 2f * PI.toFloat()
            val ux = cos(ang.toDouble()).toFloat()
            val uy = sin(ang.toDouble()).toFloat()
            val reach = pinReachTowards(board, p, ux, uy)
            if (reach <= 0f) continue

            // Three quarters of the way from the centre to the edge: clearly on the
            // pad, clearly not on its centre mark.
            val x = board.pinX[p] + ux * reach * 0.75f
            val y = board.pinY[p] + uy * reach * 0.75f
            val hit = PadSnap.nearest(board, x, y, radiusBoard = 0f)

            if (hit.pin < 0) {
                if (free < 3) {
                    println("missed: pin $p (${board.pinPadW[p]}x${board.pinPadH[p]} " +
                        "dia ${board.pinDiameter[p]}) tap %.1f,%.1f from centre"
                        .format(x - board.pinX[p], y - board.pinY[p]))
                }
                free++
            } else {
                val hitDist = hypot((hit.x - x).toDouble(), (hit.y - y).toDouble())
                val ownDist = hypot((board.pinX[p] - x).toDouble(), (board.pinY[p] - y).toDouble())
                if (hitDist > ownDist + 0.01f) {
                    if (notNearest < 3) println("not nearest: pin $p at $ownDist, got ${hit.pin} at $hitDist")
                    notNearest++
                }
            }
            checked++
        }
        val ms = (System.nanoTime() - startedAt) / 1_000_000L

        println("PadSnap on ${board.pinCount} pins: $checked taps inside a pad, " +
            "$free reported no pad, $notNearest not the nearest centre, $ms ms total " +
            "(${ms * 1000 / checked} us per query), maxPadReach ${board.maxPadReach}")

        assertTrue("taps inside a pad must find a pad, $free missed", free == 0)
        assertTrue("the nearest centre must win, $notNearest did not", notNearest == 0)
    }

    /**
     * The picker must agree with the rule the app already uses: whatever
     * [PadSnap.nearest] returns has to be the first thing the picker offers, and a
     * tap that finds nothing must offer nothing. If these two ever disagree, the
     * number the user taps and the pad that gets selected are different things.
     */
    @Test
    fun thePickerOffersWhatATapAlreadyHits() {
        assumeTrue("corpus file not present", corpus.isFile)
        val board = GenCadParser.parse(corpus.readText(Charsets.ISO_8859_1)).board

        val rnd = Random(11)
        var taps = 0
        var empty = 0
        var mismatch = 0
        var offered = 0
        var biggest = 0
        val startedAt = System.nanoTime()

        while (taps < 4000) {
            val p = rnd.nextInt(board.pinCount)
            val ang = rnd.nextFloat() * 2f * PI.toFloat()
            val ux = cos(ang.toDouble()).toFloat()
            val uy = sin(ang.toDouble()).toFloat()
            val reach = pinReachTowards(board, p, ux, uy)
            if (reach <= 0f) continue
            val x = board.pinX[p] + ux * reach * 0.75f
            val y = board.pinY[p] + uy * reach * 0.75f

            val nearest = PadSnap.nearest(board, x, y, radiusBoard = 0f)
            val got = PadSnap.candidates(board, x, y, radiusBoard = 0f)
            if (got.isEmpty()) empty++ else offered += got.size
            if (got.isNotEmpty()) biggest = maxOf(biggest, got.size)
            if (nearest.pin >= 0 && (got.isEmpty() || got[0] != nearest.pin)) {
                if (mismatch < 3) println("disagree: nearest ${nearest.pin}, offered ${got.toList()}")
                mismatch++
            }
            if (nearest.pin < 0 && got.isNotEmpty()) {
                if (mismatch < 3) println("picker offered ${got.toList()} where nearest found nothing")
                mismatch++
            }
            taps++
        }
        val ms = (System.nanoTime() - startedAt) / 1_000_000L

        println("PadSnap.candidates on ${board.pinCount} pins: $taps taps, " +
            "$empty offered nothing, average ${(offered.toDouble() / taps).format2()} pads, " +
            "biggest $biggest, $mismatch disagreements, $ms ms total " +
            "(${ms * 1000 / taps} us per query)")

        assertTrue("the picker must agree with nearest, $mismatch did not", mismatch == 0)
    }

    private fun Double.format2(): String = String.format(java.util.Locale.US, "%.2f", this)
}
