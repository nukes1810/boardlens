package com.coppertrace.viewer.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Snapping a measurement end to a pad.
 *
 * The rule being tested is the one that decides whether the number on screen is
 * the datasheet distance or the distance between two fingerprints: a tap counts
 * as a hit on a pad when it is near that pad's centre or inside its outline, and
 * the nearest centre wins.
 */
class PadSnapTest {

    @Test
    fun tapInsideALongPadSnapsToItsCentre() {
        // A 1000 x 100 bracket pad: at any useful zoom it is far wider than the
        // snap radius, so a tap in the middle of it has to find its centre.
        val board = pinBoard(
            x = floatArrayOf(0f, 2000f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(100f, 10f),
            padW = floatArrayOf(1000f, 0f), padH = floatArrayOf(100f, 0f),
        )
        val p = PadSnap.nearest(board, 400f, 10f, radiusBoard = 10f, padAllowanceBoard = 600f)
        assertEquals("a tap on the copper must snap to the pad", 0, p.pin)
        assertEquals(0f, p.x, 0f)
        assertEquals(0f, p.y, 0f)
    }

    @Test
    fun aTapBeyondTheOutlineIsAFreePoint() {
        val board = pinBoard(
            x = floatArrayOf(0f), y = floatArrayOf(0f),
            diameter = floatArrayOf(100f),
            padW = floatArrayOf(1000f), padH = floatArrayOf(100f),
        )
        // 700 along X: the pad only reaches 500, and the allowance is there to
        // widen the query, not to invent a pad that is not under the finger.
        val p = PadSnap.nearest(board, 700f, 0f, radiusBoard = 10f, padAllowanceBoard = 600f)
        assertEquals("no pad under the tap", -1, p.pin)
        assertEquals(700f, p.x, 0f)
    }

    @Test
    fun withoutTheAllowanceOnlyTheCentreRuleApplies() {
        val board = pinBoard(
            x = floatArrayOf(0f), y = floatArrayOf(0f),
            diameter = floatArrayOf(100f),
            padW = floatArrayOf(1000f), padH = floatArrayOf(100f),
        )
        val p = PadSnap.nearest(board, 400f, 0f, radiusBoard = 10f, padAllowanceBoard = 0f)
        assertEquals("the allowance is what lets an outline count", -1, p.pin)
    }

    @Test
    fun nearestCentreWinsWhenTwoPadsQualify() {
        // Both brackets contain the tap; the second centre is nearer, and that is
        // the pad whose centre the readout must use.
        val board = pinBoard(
            x = floatArrayOf(0f, 900f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(100f, 100f),
            padW = floatArrayOf(1000f, 1000f), padH = floatArrayOf(100f, 100f),
        )
        val p = PadSnap.nearest(board, 480f, 0f, radiusBoard = 10f, padAllowanceBoard = 600f)
        assertEquals(1, p.pin)
        assertEquals(900f, p.x, 0f)
    }

    @Test
    fun rotatedPadContainsAlongItsOwnAxisOnly() {
        val board = pinBoard(
            x = floatArrayOf(0f), y = floatArrayOf(0f),
            diameter = floatArrayOf(100f),
            padW = floatArrayOf(1000f), padH = floatArrayOf(100f),
            padRot = floatArrayOf(90f),
        )
        assertEquals("along the long axis, turned upright", 0,
            PadSnap.nearest(board, 0f, 400f, 10f, 600f).pin)
        assertEquals("across it the pad is only 100 wide", -1,
            PadSnap.nearest(board, 400f, 0f, 10f, 600f).pin)
    }

    @Test
    fun roundPadsContainByTheirDiameter() {
        val board = pinBoard(
            x = floatArrayOf(0f), y = floatArrayOf(0f),
            diameter = floatArrayOf(100f),
        )
        assertEquals("inside the 50 unit radius", 0,
            PadSnap.nearest(board, 40f, 0f, 1f, 60f).pin)
        assertEquals("outside it", -1,
            PadSnap.nearest(board, 60f, 0f, 1f, 60f).pin)
    }

    @Test
    fun theSideFilterKeepsUndersidePadsOut() {
        val bottom = 1 shl BoardModel.PIN_SIDE_SHIFT
        val board = pinBoard(
            x = floatArrayOf(0f, 5f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(10f, 10f),
            flags = intArrayOf(0, bottom),
        )
        val topOnly = PadSnap.nearest(board, 5f, 0f, radiusBoard = 10f) {
            board.pinSide(it) == 0
        }
        assertEquals("must fall back to the topside pad", 0, topOnly.pin)

        val both = PadSnap.nearest(board, 5f, 0f, radiusBoard = 10f)
        assertEquals("with both sides shown the nearer pad wins", 1, both.pin)
    }
}
