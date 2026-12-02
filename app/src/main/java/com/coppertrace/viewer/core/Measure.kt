package com.coppertrace.viewer.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * One end of a measurement.
 *
 * [pin] is the pad the end snapped to, or -1 for a free point placed anywhere on
 * the board. Snapping is what makes the numbers trustworthy: a finger lands
 * within a few pixels of a pad centre, and the distance between two pad centres
 * is the number on the datasheet, not the distance between two fingerprints.
 */
class MeasurePoint(val pin: Int, val x: Float, val y: Float) {

    /** True when this end is attached to a real pad. */
    val snapped: Boolean get() = pin >= 0

    override fun toString(): String = "MeasurePoint(pin=$pin, $x, $y)"
}

/**
 * Two ends of a measurement and the numbers a bench needs: centre-to-centre
 * distance, the X and Y separation, the angle, and the edge-to-edge gap between
 * the two pads.
 *
 * Everything is computed in board units and converted through
 * [BoardModel.unitsPerMm], which is millimetres per board unit. Mils are derived
 * from millimetres rather than assumed, so a file whose native unit is not mil
 * still reports the right answer.
 */
class Measurement(val from: MeasurePoint, val to: MeasurePoint, private val board: BoardModel) {

    val dx = to.x - from.x
    val dy = to.y - from.y

    /** Centre-to-centre distance, board units. */
    val centreUnits = hypot(dx.toDouble(), dy.toDouble()).toFloat()

    /** Degrees from +X in board space, -180..180. Zero when the ends coincide. */
    val angleDeg: Float = if (centreUnits <= 0f) 0f else
        Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()

    /**
     * Edge to edge, board units. Negative when the pads overlap. NaN when neither
     * end carries pad geometry, because then the only honest answer is the centre
     * distance the caller already has.
     */
    val gapUnits: Float = run {
        val a = reachOf(from, to)
        val b = reachOf(to, from)
        if (a <= 0f && b <= 0f) Float.NaN else centreUnits - a - b
    }

    val centreMm = toMm(centreUnits)
    val dxMm = toMm(dx)
    val dyMm = toMm(dy)
    val gapMm: Float = if (gapUnits.isNaN()) Float.NaN else toMm(gapUnits)

    /** Same distance in mils, derived from the millimetre value. */
    val centreMils = centreMm / MIL
    val gapMils: Float = if (gapMm.isNaN()) Float.NaN else gapMm / MIL

    /** True when at least one end is a pad, which is when the gap means anything. */
    val hasGap = !gapUnits.isNaN()

    private fun toMm(units: Float): Float = units * board.unitsPerMm

    /**
     * Distance from a pad's centre out to its edge, measured along the line to the
     * other end. A rectangular pad uses its real outline, rotated exactly the way
     * the renderer rotates it; a round pad uses its diameter.
     *
     * For a rectangle centred on the origin the boundary distance along a unit
     * direction is `hw*|lx| + hh*|ly|` in the rectangle's own frame, which is why
     * this stays correct at 90° and at 37°.
     */
    private fun reachOf(point: MeasurePoint, towards: MeasurePoint): Float {
        val p = point.pin
        if (p < 0 || p >= board.pinCount) return 0f
        val vx = towards.x - point.x
        val vy = towards.y - point.y
        val len = hypot(vx.toDouble(), vy.toDouble()).toFloat()
        if (len <= 0f) return 0f
        return pinReachTowards(board, p, vx / len, vy / len)
    }

    companion object {
        /** One mil, in millimetres. */
        const val MIL = 0.0254f
    }
}

/**
 * Distance from pin [p]'s centre out to its edge along the unit direction
 * ([ux], [uy]) in board space.
 *
 * A rectangular pad uses its real outline, rotated exactly the way
 * `BoardRenderer.addPadToPath` rotates it: for a rectangle centred on the origin
 * the boundary distance along a unit direction is `hw*|lx| + hh*|ly|` in the
 * rectangle's own frame, which is why this stays correct at 90 degrees and at 37.
 * A round pad uses its diameter.
 */
fun pinReachTowards(board: BoardModel, p: Int, ux: Float, uy: Float): Float {
    if (p < 0 || p >= board.pinCount) return 0f
    if (board.pinPadRect(p)) {
        val hw = board.pinPadW[p] * 0.5f
        val hh = board.pinPadH[p] * 0.5f
        val rad = Math.toRadians(board.pinPadRot[p].toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return hw * abs(ux * c + uy * s) + hh * abs(-ux * s + uy * c)
    }
    return board.pinDiameter[p] * 0.5f
}
