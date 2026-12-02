package com.coppertrace.viewer.core

import kotlin.math.max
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

            val near = d2 <= radiusSq
            var inside = false
            if (!near && d2 > 0f) {
                val d = sqrt(d2)
                // Pointing from the pad centre to the tap: a tap inside the outline
                // is a hit on that pad even when it is nowhere near its centre.
                inside = d <= pinReachTowards(board, p, dx / d, dy / d)
            }
            if (!near && !inside) continue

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
