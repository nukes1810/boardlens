package com.boardlens.viewer.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Choosing the pad that a measurement end belongs to.
 *
 * A finger lands on the copper, not on the centre mark, and once the view is
 * zoomed in a pad is many times the snap radius on screen. So a tap counts as a
 * hit on a pad when it is either within [radiusBoard] of that pad's centre or
 * inside the pad's own outline, and the nearest centre wins. Snapping to the
 * centre is what makes the readout the datasheet distance rather than the
 * distance between two fingerprints.
 *
 * [padAllowanceBoard] bounds how far outside the radius a pad outline may still
 * count. It defaults to the largest pad on the board, which is what makes the rule
 * exact: every pad that could contain the point is in the query. The query stays
 * cheap because it is a board-space box on a grid that already bounds the candidate
 * count, and that box is the same size at every zoom.
 *
 * [accept] filters by board side, so a measurement taken while looking at the
 * top side does not snap to a pad on the underside.
 */
object PadSnap {

    /**
     * Every pad one tap could mean, nearest first, at most [limit] of them.
     *
     * [nearest] answers "which pad is this", which is the right answer while pads
     * sit further apart than a fingertip. It is the wrong answer at 400%, where a
     * fingertip covers the whole of a SOT-23 and the nearest centre is a coin
     * toss - the pad the user meant is regularly the second one in the list. This
     * hands the whole short list to the UI so it can ask instead of guess.
     *
     * The hit rule is the same as [nearest]'s, so the picker offers exactly the
     * pads a tap already counts as hitting and nothing else.
     */
    fun candidates(
        board: BoardModel,
        x: Float,
        y: Float,
        radiusBoard: Float,
        limit: Int = 6,
        padAllowanceBoard: Float = board.maxPadReach,
        minSeparationBoard: Float = 0f,
        accept: (Int) -> Boolean = { true },
    ): IntArray {
        if (limit <= 0) return IntArray(0)
        val grid = board.pinGrid
        val reach = radiusBoard + max(0f, padAllowanceBoard)
        val hits = grid.query(x - reach, y - reach, x + reach, y + reach)
        val radiusSq = radiusBoard * radiusBoard
        val reachSq = reach * reach
        val sepSq = minSeparationBoard * minSeparationBoard

        // A short list kept sorted as it fills, rather than sorting the query: at
        // fit zoom the query box is widened by the largest pad on the board, which
        // is a 92 mm bracket tab on one corpus board, and thousands of pins fall in
        // it. Only the handful that actually count as a hit are ever touched.
        val best = IntArray(limit) { -1 }
        val bestDist = FloatArray(limit) { Float.MAX_VALUE }
        var count = 0
        for (i in 0 until grid.queryCount) {
            val p = hits[i]
            if (!accept(p)) continue
            val dx = x - board.pinX[p]
            val dy = y - board.pinY[p]
            val d2 = dx * dx + dy * dy
            if (d2 > reachSq) continue
            if (!countsAsHit(board, p, dx, dy, d2, radiusSq)) continue
            val d = sqrt(d2)

            // Two pads closer than [minSeparationBoard] are one dot on the screen,
            // and a card that offers two of them is noise: the user asked for the
            // part, not for a choice between two points they cannot tell apart.
            if (sepSq > 0f) {
                var tooClose = false
                for (k in 0 until count) {
                    val q = best[k]
                    if (q < 0) continue
                    val qx = board.pinX[q] - board.pinX[p]
                    val qy = board.pinY[q] - board.pinY[p]
                    if (qx * qx + qy * qy < sepSq) {
                        tooClose = true
                        break
                    }
                }
                if (tooClose) continue
            }

            var at = min(count, limit - 1)
            while (at > 0 && bestDist[at - 1] > d) at--
            if (bestDist[at] <= d) continue
            for (k in min(count, limit - 1) downTo at + 1) {
                best[k] = best[k - 1]
                bestDist[k] = bestDist[k - 1]
            }
            best[at] = p
            bestDist[at] = d
            if (count < limit) count++
        }
        return best.copyOf(count)
    }

    /**
     * Radius, in screen pixels, of the ring the picker draws around a pad of this
     * board-space diameter at this zoom. The marker and the follow-up tap both come
     * from here, so the line the user aims at and the area that answers are the
     * same line.
     */
    fun ringPx(padDiameter: Float, scale: Float): Float =
        max(padDiameter * scale, 8f) + 6f

    /**
     * Which candidate a tap answered.
     *
     * [cx], [cy] and [ring] are the screen position and ring radius of [pickPins],
     * in the same order. A tap scores zero anywhere inside a ring and one point per
     * pixel outside it, and the lowest score within [slopPx] wins. Scoring from the
     * ring rather than the centre is what makes this work on a large pad, where the
     * centre the label sits on is a hundred pixels from the line being pointed at.
     *
     * Returns -1 when the tap is further than [slopPx] from every ring: that is not
     * an answer to the picker, it is a new question.
     */
    fun pickAt(
        pickPins: IntArray,
        cx: FloatArray,
        cy: FloatArray,
        ring: FloatArray,
        sx: Float,
        sy: Float,
        slopPx: Float,
    ): Int {
        var best = -1
        var bestScore = slopPx
        for (i in pickPins.indices) {
            val p = pickPins[i]
            if (p < 0) continue
            val dx = cx[i] - sx
            val dy = cy[i] - sy
            val d = sqrt(dx * dx + dy * dy)
            val score = if (d <= ring[i]) 0f else d - ring[i]
            if (score < bestScore) {
                bestScore = score
                best = p
            }
        }
        return best
    }

    /**
     * Whether a tap at [x],[y] counts as a hit on pad [p]: within the radius of
     * its centre, or inside the pad's own outline.
     */
    private fun countsAsHit(
        board: BoardModel,
        p: Int,
        dx: Float,
        dy: Float,
        d2: Float,
        radiusSq: Float,
    ): Boolean {
        if (d2 <= radiusSq) return true
        if (d2 <= 0f) return true
        val d = sqrt(d2)
        return d <= pinReachTowards(board, p, dx / d, dy / d)
    }

    fun nearest(
        board: BoardModel,
        x: Float,
        y: Float,
        radiusBoard: Float,
        padAllowanceBoard: Float = board.maxPadReach,
        accept: (Int) -> Boolean = { true },
    ): MeasurePoint {
        val grid = board.pinGrid
        val reach = radiusBoard + max(0f, padAllowanceBoard)
        val hits = grid.query(x - reach, y - reach, x + reach, y + reach)
        val radiusSq = radiusBoard * radiusBoard
        val reachSq = reach * reach

        var best = -1
        var bestDist = Float.MAX_VALUE
        for (i in 0 until grid.queryCount) {
            val p = hits[i]
            if (!accept(p)) continue
            val dx = x - board.pinX[p]
            val dy = y - board.pinY[p]
            val d2 = dx * dx + dy * dy
            if (d2 > reachSq) continue
            if (!countsAsHit(board, p, dx, dy, d2, radiusSq)) continue

            val d = sqrt(d2)
            if (d < bestDist) {
                bestDist = d
                best = p
            }
        }
        return if (best >= 0) MeasurePoint(best, board.pinX[best], board.pinY[best])
        else MeasurePoint(-1, x, y)
    }
}
