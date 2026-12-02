package com.coppertrace.viewer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The measure tool is the one feature whose whole value is being right about a
 * number, so the arithmetic is tested rather than eyeballed: unit conversion,
 * edge-to-edge gap, and the rotated rectangular pads a real board is full of.
 */
class MeasureTest {

    private fun point(board: BoardModel, pin: Int) =
        MeasurePoint(pin, board.pinX[pin], board.pinY[pin])

    @Test
    fun distanceConvertsThroughUnitsPerMm() {
        // A mil-normalised board: 1000 units along X is exactly one inch.
        val board = board(
            x = floatArrayOf(0f, 1000f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(0f, 0f), unitsPerMm = 0.0254f,
        )
        val m = Measurement(point(board, 0), point(board, 1), board)
        assertEquals(25.4f, m.centreMm, 1e-4f)
        assertEquals(1000f, m.centreMils, 0.01f)
        assertEquals(0f, m.dyMm, 1e-6f)
        assertEquals(0f, m.angleDeg, 1e-4f)
    }

    @Test
    fun deltaAndAngleAreSigned() {
        val board = board(
            x = floatArrayOf(0f, -30f), y = floatArrayOf(0f, -40f),
            diameter = floatArrayOf(0f, 0f), unitsPerMm = 1f,
        )
        val m = Measurement(point(board, 0), point(board, 1), board)
        assertEquals(50f, m.centreUnits, 1e-4f)
        assertEquals(-30f, m.dxMm, 1e-4f)
        assertEquals(-40f, m.dyMm, 1e-4f)
        // Third quadrant, measured from +X: -180..180, not +143.
        assertEquals(-126.87f, m.angleDeg, 0.01f)
    }

    @Test
    fun gapIsEdgeToEdgeForRoundPads() {
        val board = board(
            x = floatArrayOf(0f, 100f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(60f, 60f), unitsPerMm = 1f,
        )
        val m = Measurement(point(board, 0), point(board, 1), board)
        assertTrue("two round pads must report a gap", m.hasGap)
        assertEquals(40f, m.gapUnits, 1e-4f)
    }

    @Test
    fun overlappingPadsReportANegativeGap() {
        val board = board(
            x = floatArrayOf(0f, 40f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(60f, 60f), unitsPerMm = 1f,
        )
        val m = Measurement(point(board, 0), point(board, 1), board)
        assertEquals(-20f, m.gapUnits, 1e-4f)
    }

    @Test
    fun gapUsesTheRealPadOutlineNotItsDiameter() {
        // A 100 x 20 pad measured along its long axis reaches 50, not the 50 of its
        // diameter either - the distinction shows up when the axis turns.
        val board = board(
            x = floatArrayOf(0f, 100f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(100f, 10f),
            padW = floatArrayOf(100f, 0f), padH = floatArrayOf(20f, 0f),
            padRot = floatArrayOf(0f, 0f), unitsPerMm = 1f,
        )
        val m = Measurement(point(board, 0), point(board, 1), board)
        assertEquals(45f, m.gapUnits, 1e-4f)
    }

    @Test
    fun rotatedPadReachesAlongItsOwnAxis() {
        // Same pad turned 90 degrees: along +X it only reaches its half height.
        val board = board(
            x = floatArrayOf(0f, 100f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(100f, 10f),
            padW = floatArrayOf(100f, 0f), padH = floatArrayOf(20f, 0f),
            padRot = floatArrayOf(90f, 0f), unitsPerMm = 1f,
        )
        val m = Measurement(point(board, 0), point(board, 1), board)
        assertEquals(85f, m.gapUnits, 1e-4f)
    }

    @Test
    fun diagonalGapUsesTheRectangleSupportFunction() {
        // Measured at 45 degrees across a 100 x 20 pad that is not itself rotated:
        // the boundary distance is hw*|lx| + hh*|ly| = 50*0.7071 + 10*0.7071, which
        // is neither the half width nor the half height.
        val board = board(
            x = floatArrayOf(0f, 100f), y = floatArrayOf(0f, 100f),
            diameter = floatArrayOf(100f, 0f),
            padW = floatArrayOf(100f, 0f), padH = floatArrayOf(20f, 0f),
            padRot = floatArrayOf(0f, 0f), unitsPerMm = 1f,
        )
        val m = Measurement(point(board, 0), point(board, 1), board)
        assertEquals(141.421f, m.centreUnits, 0.01f)
        assertEquals(141.421f - 42.426f, m.gapUnits, 0.01f)
    }

    @Test
    fun freePointsReportNoGap() {
        // A tap on bare board has no pad edge, so the only honest answer is the
        // centre distance, which the caller already has.
        val board = board(
            x = floatArrayOf(0f, 100f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(60f, 60f), unitsPerMm = 1f,
        )
        val m = Measurement(MeasurePoint(-1, 0f, 0f), MeasurePoint(-1, 100f, 0f), board)
        assertEquals(100f, m.centreUnits, 1e-4f)
        assertTrue("a free point has no edge to measure from", !m.hasGap)
        assertTrue(m.gapMm.isNaN())
    }

    @Test
    fun oneFreeEndStillMeasuresFromThePadThatExists() {
        val board = board(
            x = floatArrayOf(0f, 100f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(60f, 0f), unitsPerMm = 1f,
        )
        val m = Measurement(point(board, 0), MeasurePoint(-1, 100f, 0f), board)
        assertEquals(70f, m.gapUnits, 1e-4f)
    }

    @Test
    fun coincidentPointsAreNotADivisionByZero() {
        val board = board(
            x = floatArrayOf(0f), y = floatArrayOf(0f),
            diameter = floatArrayOf(60f), unitsPerMm = 1f,
        )
        val m = Measurement(point(board, 0), point(board, 0), board)
        assertEquals(0f, m.centreUnits, 0f)
        assertEquals(0f, m.angleDeg, 0f)
        // A zero-length measurement has no direction, so there is no edge to
        // measure to: NaN rather than a division by zero or a made-up number.
        assertTrue(m.gapUnits.isNaN())
        assertTrue(!m.hasGap)
    }

    /** Small board with just the pin tables the measure code reads. */
    private fun board(
        x: FloatArray,
        y: FloatArray,
        diameter: FloatArray,
        padW: FloatArray = FloatArray(x.size),
        padH: FloatArray = FloatArray(x.size),
        padRot: FloatArray = FloatArray(x.size),
        unitsPerMm: Float,
    ): BoardModel {
        val pins = x.size
        return BoardModel(
            formatName = "test",
            unitsPerMm = unitsPerMm,
            minX = 0, minY = 0, maxX = 100, maxY = 100,
            componentCount = 1,
            compName = IntArray(1),
            compMfg = IntArray(1),
            compPinCount = IntArray(1),
            compType = IntArray(1),
            compFlags = IntArray(1),
            compCenterX = FloatArray(1),
            compCenterY = FloatArray(1),
            compExpanse = FloatArray(1),
            compPoly = FloatArray(0),
            compPolyOffset = IntArray(1),
            compHullCount = IntArray(1),
            compMinX = FloatArray(1),
            compMinY = FloatArray(1),
            compMaxX = FloatArray(1),
            compMaxY = FloatArray(1),
            pinCount = pins,
            pinComp = IntArray(pins),
            pinNet = IntArray(pins),
            pinNumber = IntArray(pins),
            pinName = IntArray(pins),
            pinFlags = IntArray(pins),
            pinX = x,
            pinY = y,
            pinDiameter = diameter,
            pinPadW = padW,
            pinPadH = padH,
            pinPadRot = padRot,
            netCount = 1,
            netName = IntArray(1),
            netNumber = IntArray(1),
            netPinCount = IntArray(1),
            netFlags = IntArray(1),
            outlinePoints = IntArray(0),
            outlineSegments = IntArray(0),
            strings = arrayOf(""),
        )
    }
}
