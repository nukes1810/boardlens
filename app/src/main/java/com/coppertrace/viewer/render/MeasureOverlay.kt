package com.coppertrace.viewer.render

import android.graphics.DashPathEffect
import android.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.coppertrace.viewer.core.MeasurePoint
import kotlin.math.hypot

/**
 * The measurement overlay: crosshairs on the two ends, the dimension line between
 * them, the dashed X/Y legs that make the separation visible on the board, and the
 * distance printed alongside.
 *
 * Drawn after [BoardRenderer] so it is never buried under copper or a part fill,
 * and in screen space like everything else that reaches the canvas.
 */
object MeasureOverlay {

    private const val ARM_PX = 15f
    private const val RING_PX = 9f
    private const val TICK_PX = 11f
    private const val TEXT_PX = 16f
    private const val END_TEXT_PX = 13f
    private const val OFFSET_PX = 14f

    private val strokePaint = Paint().apply {
        style = Paint.Style.STROKE
        isAntiAlias = true
        strokeCap = Paint.Cap.BUTT
    }
    private val textPaint = Paint().apply { isAntiAlias = true }

    /**
     * [readout] is the distance text, already formatted by the UI so the units and
     * wording come from string resources rather than from here.
     */
    fun draw(
        scope: DrawScope,
        vp: Viewport,
        palette: BoardPalette,
        from: MeasurePoint?,
        to: MeasurePoint?,
        readout: String?,
    ) {
        val a = from ?: return
        val canvas = scope.drawContext.canvas.nativeCanvas
        val ax = vp.boardToScreenX(a.x, a.y)
        val ay = vp.boardToScreenY(a.x, a.y)
        drawCrosshair(canvas, ax, ay, palette.measurePoint.toArgb())
        drawHaloText(canvas, "A", ax + RING_PX + 3f, ay - RING_PX - 3f, END_TEXT_PX,
            palette.measureText.toArgb(), palette.background.toArgb())

        val b = to ?: return
        val bx = vp.boardToScreenX(b.x, b.y)
        val by = vp.boardToScreenY(b.x, b.y)
        drawCrosshair(canvas, bx, by, palette.measurePoint.toArgb())
        drawHaloText(canvas, "B", bx + RING_PX + 3f, by - RING_PX - 3f, END_TEXT_PX,
            palette.measureText.toArgb(), palette.background.toArgb())

        val dx = bx - ax
        val dy = by - ay
        val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (len <= 0f) return

        // The X/Y legs: which way to count the squares when the line runs
        // diagonally across a grid of parts.
        strokePaint.pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f)
        strokePaint.strokeWidth = 1.4f
        strokePaint.color = palette.measureDelta.toArgb()
        canvas.drawLine(ax, ay, bx, ay, strokePaint)
        canvas.drawLine(bx, ay, bx, by, strokePaint)
        strokePaint.pathEffect = null

        // The dimension line itself, with a tick square at each end so the span
        // reads as a span rather than as another trace on the board.
        strokePaint.strokeWidth = 2f
        strokePaint.color = palette.measureLine.toArgb()
        canvas.drawLine(ax, ay, bx, by, strokePaint)
        val ux = dx / len
        val uy = dy / len
        val px = -uy
        val py = ux
        for ((cx, cy) in arrayOf(ax to ay, bx to by)) {
            canvas.drawLine(cx - px * TICK_PX, cy - py * TICK_PX,
                cx + px * TICK_PX, cy + py * TICK_PX, strokePaint)
        }

        val label = readout ?: return
        textPaint.textSize = TEXT_PX
        val tw = textPaint.measureText(label)
        val midX = (ax + bx) * 0.5f
        val midY = (ay + by) * 0.5f
        // Put the text on whichever side of the line has room, then slide it back
        // inside the canvas: at fit zoom the line often runs along the edge.
        var tx = midX + px * OFFSET_PX - tw / 2f
        var ty = midY + py * OFFSET_PX
        if (tx < 4f) tx = midX - px * OFFSET_PX - tw / 2f
        if (tx + tw > canvas.width - 4f) tx = canvas.width - tw - 4f
        if (tx < 4f) tx = 4f
        if (ty < TEXT_PX + 4f) ty = midY - py * OFFSET_PX + TEXT_PX
        if (ty > canvas.height - 6f) ty = canvas.height - 6f
        drawHaloText(canvas, label, tx, ty, TEXT_PX,
            palette.measureText.toArgb(), palette.background.toArgb())
    }

    private fun drawCrosshair(canvas: android.graphics.Canvas, x: Float, y: Float, colour: Int) {
        strokePaint.strokeWidth = 1.6f
        strokePaint.color = colour
        canvas.drawLine(x - ARM_PX, y, x - RING_PX, y, strokePaint)
        canvas.drawLine(x + RING_PX, y, x + ARM_PX, y, strokePaint)
        canvas.drawLine(x, y - ARM_PX, x, y - RING_PX, strokePaint)
        canvas.drawLine(x, y + RING_PX, x, y + ARM_PX, strokePaint)
        canvas.drawCircle(x, y, RING_PX, strokePaint)
    }

    /**
     * Text with a dark outline behind the glyphs, so the readout stays legible on
     * top of copper. Assumes `textPaint.textSize` is already set.
     */
    private fun drawHaloText(
        canvas: android.graphics.Canvas,
        value: String,
        x: Float,
        y: Float,
        size: Float,
        colour: Int,
        halo: Int,
    ) {
        textPaint.textSize = size
        textPaint.style = Paint.Style.FILL_AND_STROKE
        textPaint.strokeWidth = size * 0.4f
        textPaint.color = halo
        canvas.drawText(value, x, y, textPaint)
        textPaint.style = Paint.Style.FILL
        textPaint.color = colour
        canvas.drawText(value, x, y, textPaint)
    }
}
