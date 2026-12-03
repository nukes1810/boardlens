package com.coppertrace.viewer.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The board -> screen transform, and in particular its orientation. Board
 * coordinates point up and screen coordinates point down, and getting that sign
 * wrong is invisible in a test of anything else: the board still draws, it is just
 * upside down, which puts a PCIe card's edge fingers at the top and its bracket
 * tab off the corner.
 */
class ViewportTest {

    private fun viewport(rotation: Float = 0f, mirrored: Boolean = false): Viewport {
        val vp = Viewport()
        vp.canvasWidth = 1000f
        vp.canvasHeight = 500f
        vp.scale = 1f
        vp.rotationDeg = rotation
        vp.mirrored = mirrored
        vp.centreBoardX = 0f
        vp.centreBoardY = 0f
        return vp
    }

    @Test
    fun `board plus y is up on screen`() {
        val vp = viewport()
        assertEquals(150f, vp.boardToScreenY(0f, 100f), 0.01f)
        assertEquals(350f, vp.boardToScreenY(0f, -100f), 0.01f)
    }

    @Test
    fun `board plus x is right on screen`() {
        val vp = viewport()
        assertEquals(600f, vp.boardToScreenX(100f, 0f), 0.01f)
        assertEquals(400f, vp.boardToScreenX(-100f, 0f), 0.01f)
    }

    @Test
    fun `mirroring flips x only`() {
        val vp = viewport(mirrored = true)
        assertEquals(400f, vp.boardToScreenX(100f, 0f), 0.01f)
        assertEquals(150f, vp.boardToScreenY(0f, 100f), 0.01f)
    }

    /**
     * The inverse has to follow the forward transform through every combination,
     * because hit testing, the measure snap and the visible-area query all go
     * through it.
     */
    @Test
    fun `screen to board inverts the transform`() {
        val out = FloatArray(2)
        for (rotation in floatArrayOf(0f, 30f, 90f, 137f, 180f, 271f)) {
            for (mirrored in booleanArrayOf(false, true)) {
                val vp = viewport(rotation, mirrored)
                vp.centreBoardX = 37f
                vp.centreBoardY = -91f
                vp.offsetX = -120f
                vp.offsetY = 45f
                for (x in floatArrayOf(-4000f, -13f, 0f, 12f, 6900f)) {
                    for (y in floatArrayOf(-230f, 0f, 91f, 2000f, 5600f)) {
                        val sx = vp.boardToScreenX(x, y)
                        val sy = vp.boardToScreenY(x, y)
                        vp.screenToBoard(sx, sy, out)
                        assertEquals("x at rot=$rotation mirror=$mirrored", x, out[0], 0.05f)
                        assertEquals("y at rot=$rotation mirror=$mirrored", y, out[1], 0.05f)
                    }
                }
            }
        }
    }

    /** A quarter turn: +x moves to the up direction, +y to the left. */
    @Test
    fun `a quarter turn puts plus x up`() {
        val vp = viewport(rotation = 90f)
        assertTrue(vp.boardToScreenY(100f, 0f) < 250f)
        assertTrue(vp.boardToScreenX(0f, 100f) < 500f)
        // cos/sin of 90 degrees are not exact in floats, hence the 1 px tolerance.
        assertEquals(500f, vp.boardToScreenX(100f, 0f), 1f)
        assertEquals(250f, vp.boardToScreenY(0f, 100f), 1f)
    }

    @Test
    fun `fit centres the box and keeps it inside the canvas`() {
        val vp = viewport()
        vp.fit(-1463f, -231f, 6920f, 4217f, margin = 300f, padding = 24f)
        // Height is the limit: 5048 units of box into 452 px of canvas.
        assertEquals(452f / 5048f, vp.scale, 1e-4f)
        val cx = 2728.5f; val cy = 1993f
        assertEquals(500f, vp.boardToScreenX(cx, cy), 0.01f)
        assertEquals(250f, vp.boardToScreenY(cx, cy), 0.01f)

        val left = vp.boardToScreenX(-1763f, cy)
        val right = vp.boardToScreenX(7220f, cy)
        val top = vp.boardToScreenY(cx, 4517f)
        val bottom = vp.boardToScreenY(cx, -531f)
        assertTrue("left=$left", left >= 24f - 0.01f)
        assertTrue("right=$right", right <= 1000f - 24f + 0.01f)
        assertTrue("top=$top", top >= 24f - 0.01f)
        assertTrue("bottom=$bottom", bottom <= 500f - 24f + 0.01f)
        // The low-y edge of the card, where its PCIe fingers are, stays at the
        // bottom of the screen.
        assertTrue("top=$top bottom=$bottom", bottom > top)
    }

    /**
     * The floating control column sits over the right of the canvas, so fitting
     * into the whole canvas centres the card underneath it - on a phone that hides
     * the right third of the board, which is where the connectors are. The inset
     * gives that strip back.
     */
    @Test
    fun `fit holds the box clear of a right hand inset`() {
        val inset = 112f
        val vp = viewport()
        vp.fit(-4000f, -100f, 4000f, 100f, padding = 24f, rightInset = inset)

        // Width is the limit, and the usable width is the canvas less the padding
        // on both sides and the column on the right.
        assertEquals((1000f - 48f - inset) / 8000f, vp.scale, 1e-4f)

        val left = vp.boardToScreenX(-4000f, 0f)
        val right = vp.boardToScreenX(4000f, 0f)
        assertTrue("left=$left", left >= 24f - 0.01f)
        assertTrue("right=$right", right <= 1000f - 24f - inset + 0.01f)
        // The box is centred in what is left, not shoved into a corner.
        assertEquals((24f + 1000f - 24f - inset) / 2f, (left + right) / 2f, 0.01f)
    }

    @Test
    fun `centerOn puts a board point at the canvas centre`() {
        val vp = viewport()
        vp.fit(-100f, -100f, 100f, 100f)
        vp.centerOn(37f, -91f)
        assertEquals(500f, vp.boardToScreenX(37f, -91f), 0.01f)
        assertEquals(250f, vp.boardToScreenY(37f, -91f), 0.01f)
    }

    @Test
    fun `zoomAround holds the point under the finger still`() {
        val vp = viewport()
        vp.fit(-1000f, -1000f, 1000f, 1000f)
        val sx = 720f; val sy = 180f
        val before = FloatArray(2)
        vp.screenToBoard(sx, sy, before)
        assertTrue(vp.zoomAround(3.7f, sx, sy))
        assertEquals(sx, vp.boardToScreenX(before[0], before[1]), 0.5f)
        assertEquals(sy, vp.boardToScreenY(before[0], before[1]), 0.5f)
    }
}
