package com.coppertrace.viewer.render

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Board-space -> screen-space transform:
 *
 * `screen = offset + canvasCentre + rotate(mirror(board) - centreBoard) * scale`
 *
 * with the y term subtracted, because board coordinates point up (as they do in
 * GenCAD and every CAD tool) and screen coordinates point down.
 *
 * Board units are mil for .brd files, so [scale] is pixels per mil.
 */
class Viewport {
    var scale = 0.01f
    var offsetX = 0f
    var offsetY = 0f

    /**
     * Scale limits (pixels per board unit), refreshed by the canvas from the
     * display density: 1 px == 4 mil at [minScale], 0.02 mil at [maxScale].
     * Beyond either the view is useless or endless.
     */
    var minScale = 1f / 4000f
    var maxScale = 1f / 0.02f

    /** Degrees, applied around the canvas centre. */
    var rotationDeg = 0f

    /** Mirror left/right, like OpenBoardView's `,` key. */
    var mirrored = false

    /** Board side filter: see BoardModel.SIDE_*. */
    var side = SIDE_BOTH

    var canvasWidth = 0f
    var canvasHeight = 0f

    /** Board centre in board units, used as the rotation pivot. */
    var centreBoardX = 0f
    var centreBoardY = 0f

    /**
     * Rotation cosine/sine, recomputed only when [rotationDeg] changes. These are
     * read for every point of every polygon, pin and outline segment in a frame,
     * so calling `Math.cos`/`Math.sin` per point costs hundreds of thousands of
     * transcendental calls and is what pushed a pan past the input deadline.
     */
    private var trigRotationDeg = Float.NaN
    private var cosRad = 1f
    private var sinRad = 0f

    private fun trig() {
        if (rotationDeg == trigRotationDeg) return
        trigRotationDeg = rotationDeg
        val rad = Math.toRadians(rotationDeg.toDouble())
        cosRad = cos(rad).toFloat()
        sinRad = sin(rad).toFloat()
    }

    fun boardToScreenX(x: Float, y: Float): Float {
        trig()
        val bx = if (mirrored) -x else x
        val dx = bx - centreBoardX
        val dy = y - centreBoardY
        val rx = dx * cosRad - dy * sinRad
        return offsetX + canvasWidth / 2f + rx * scale
    }

    fun boardToScreenY(x: Float, y: Float): Float {
        trig()
        val bx = if (mirrored) -x else x
        val dx = bx - centreBoardX
        val dy = y - centreBoardY
        val ry = dx * sinRad + dy * cosRad
        // Board +y is up and screen +y is down, so the rotated offset is subtracted.
        // Without it the card is drawn upside down: on MS-V388 the PCIe edge
        // fingers of CN5001, which sit at y = -91 along the bottom of the card,
        // came out along the top, and the bracket tab hung off the top-left corner.
        return offsetY + canvasHeight / 2f - ry * scale
    }

    /** Inverse transform; result is written to `out[0]`/`out[1]`. */
    fun screenToBoard(sx: Float, sy: Float, out: FloatArray) {
        trig()
        val rx = (sx - offsetX - canvasWidth / 2f) / scale
        val ry = -(sy - offsetY - canvasHeight / 2f) / scale
        val dx = rx * cosRad + ry * sinRad
        val dy = -rx * sinRad + ry * cosRad
        var x = dx + centreBoardX
        val y = dy + centreBoardY
        if (mirrored) x = -x
        out[0] = x
        out[1] = y
    }

    /**
     * Scales and centres the board so it fits the canvas.
     *
     * [margin] is board-space breathing room added around the bounding box. The
     * box is built from pins, outline and copper, but a pad is drawn around its
     * pin and a part label around its box, so without a margin the parts on the
     * board edge are flush against the canvas and their names get cut off.
     *
     * [rightInset] is screen-space space held back on the right, for the floating
     * control column: fitting into the whole canvas puts those buttons on top of
     * the board's right-hand edge, which is where the connectors usually are.
     */
    fun fit(
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        margin: Float = 0f,
        padding: Float = 24f,
        rightInset: Float = 0f,
    ) {
        if (canvasWidth <= 0f || canvasHeight <= 0f) return
        val x0 = minX - margin
        val y0 = minY - margin
        val x1 = maxX + margin
        val y1 = maxY + margin
        val bw = max(1f, x1 - x0)
        val bh = max(1f, y1 - y0)
        val availW = max(1f, canvasWidth - padding * 2f - rightInset)
        val availH = max(1f, canvasHeight - padding * 2f)

        centreBoardX = (x0 + x1) / 2f
        centreBoardY = (y0 + y1) / 2f

        val rotated = rotationDeg % 180f != 0f
        val sx = if (rotated) availH / bw else availW / bw
        val sy = if (rotated) availW / bh else availH / bh
        scale = min(sx, sy)
        // Half the inset, because the box is centred in what is left: shifting the
        // centre left by half of it lands the box between `padding` and
        // `canvasWidth - padding - rightInset`.
        offsetX = -rightInset / 2f
        offsetY = 0f
    }

    /**
     * Multiplies [scale] by [factor], keeping the board point currently under the
     * screen position (`screenX`, `screenY`) in place. Returns false when the
     * factor is a no-op or the scale is already clamped.
     */
    fun zoomAround(factor: Float, screenX: Float, screenY: Float): Boolean {
        if (factor <= 0f || factor.isNaN() || factor.isInfinite()) return false
        if (abs(factor - 1f) < 0.0001f) return false
        val target = (scale * factor).coerceIn(minScale, maxScale)
        if (target == scale) return false

        val anchor = FloatArray(2)
        screenToBoard(screenX, screenY, anchor)
        scale = target
        offsetX += screenX - boardToScreenX(anchor[0], anchor[1])
        offsetY += screenY - boardToScreenY(anchor[0], anchor[1])
        return true
    }

    /** Pans the view so the given board point sits at the canvas centre. */
    fun centerOn(boardX: Float, boardY: Float) {
        trig()
        val bx = if (mirrored) -boardX else boardX
        val dx = bx - centreBoardX
        val dy = boardY - centreBoardY
        val rx = dx * cosRad - dy * sinRad
        val ry = dx * sinRad + dy * cosRad
        offsetX = -rx * scale
        offsetY = ry * scale
    }

    fun zoomPercent(): Int {
        if (fitScale <= 0f) return 100
        return (scale * 100f / fitScale).toInt()
    }

    /** Scale that currently fits the whole board, used only for the readout. */
    var fitScale = scale
        private set

    fun rememberFitScale() {
        fitScale = scale
    }

    companion object {
        const val SIDE_BOTH = 2
        const val SIDE_TOP = 0
        const val SIDE_BOTTOM = 1
    }
}
