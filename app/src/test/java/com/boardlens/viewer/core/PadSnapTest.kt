package com.boardlens.viewer.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    // The picker has to offer exactly what a tap already counts as hitting, or the
    // numbers on the board and the number the user meant stop meaning the same
    // thing. These tests hold that contract.

    @Test
    fun aTapBetweenTwoPadsOffersBothNearestFirst() {
        val board = pinBoard(
            x = floatArrayOf(0f, 18f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(10f, 10f),
        )
        val got = PadSnap.candidates(board, 9f, 0f, radiusBoard = 10f)
        assertEquals(2, got.size)
        assertEquals("the nearer pad is first", 0, got[0])
        assertEquals(1, got[1])
    }

    @Test
    fun theOfferedListAgreesWithNearest() {
        // A long pad, a round pad and a pad that is nowhere near: the picker must
        // offer the first two in the same order nearest() would rank them, and must
        // not offer the third, which is the pad a tap is not allowed to hit.
        val board = pinBoard(
            x = floatArrayOf(0f, 400f, 900f), y = floatArrayOf(0f, 0f, 0f),
            diameter = floatArrayOf(10f, 10f, 10f),
            padW = floatArrayOf(1000f, 0f, 0f), padH = floatArrayOf(100f, 0f, 0f),
        )
        val tap = 400f
        val nearest = PadSnap.nearest(board, tap, 0f, radiusBoard = 10f, padAllowanceBoard = 600f)
        val got = PadSnap.candidates(board, tap, 0f, radiusBoard = 10f, padAllowanceBoard = 600f)
        assertEquals(nearest.pin, got[0])
        assertEquals("the far pad is not a hit and is not offered", 2, got.size)
        assertEquals(1, got[0])
        assertEquals(0, got[1])
    }

    @Test
    fun theListIsCappedAndStaysSorted() {
        val n = 20
        val board = pinBoard(
            x = FloatArray(n) { it * 4f }, y = FloatArray(n),
            diameter = FloatArray(n) { 2f },
        )
        val got = PadSnap.candidates(board, 0f, 0f, radiusBoard = 100f, limit = 5)
        assertEquals(5, got.size)
        for (i in got.indices) assertEquals("rank $i", i, got[i])
    }

    @Test
    fun padsCloserThanTheSeparationCollapseToOne() {
        // A BGA at fit zoom: every pad is a dot and the dots are on top of each
        // other. Six rows offering six of them is noise, so only one survives.
        val n = 16
        val board = pinBoard(
            x = FloatArray(n) { (it % 4) * 3f }, y = FloatArray(n) { (it / 4) * 3f },
            diameter = FloatArray(n) { 2f },
        )
        assertEquals("one dot, one choice", 1,
            PadSnap.candidates(board, 4.5f, 3f, radiusBoard = 20f, minSeparationBoard = 16f).size)
        assertEquals("without the filter they are all offered", 16,
            PadSnap.candidates(board, 4.5f, 3f, radiusBoard = 20f, limit = 16).size)
    }

    @Test
    fun padsFarEnoughApartToAimAtStaySeparate() {
        val n = 16
        val board = pinBoard(
            x = FloatArray(n) { (it % 4) * 40f }, y = FloatArray(n) { (it / 4) * 40f },
            diameter = FloatArray(n) { 2f },
        )
        val got = PadSnap.candidates(
            board, 40f, 40f, radiusBoard = 60f, limit = 16, minSeparationBoard = 16f,
        )
        assertEquals("every pad is its own target", 9, got.size)
        assertEquals("the tapped pad is still first", 5, got[0])
    }

    @Test
    fun thePickerHonoursTheSideFilter() {
        val bottom = 1 shl BoardModel.PIN_SIDE_SHIFT
        val board = pinBoard(
            x = floatArrayOf(0f, 5f), y = floatArrayOf(0f, 0f),
            diameter = floatArrayOf(10f, 10f),
            flags = intArrayOf(0, bottom),
        )
        val got = PadSnap.candidates(board, 5f, 0f, radiusBoard = 10f) {
            board.pinSide(it) == 0
        }
        assertArrayEquals(intArrayOf(0), got)
    }

    @Test
    fun aTapWithNothingUnderItOffersNothing() {
        val board = pinBoard(x = floatArrayOf(0f), y = floatArrayOf(0f), diameter = floatArrayOf(10f))
        assertEquals(0, PadSnap.candidates(board, 500f, 500f, radiusBoard = 10f).size)
        assertEquals(0, PadSnap.candidates(board, 0f, 0f, radiusBoard = 10f, limit = 0).size)
    }

    // Answering the picker. The ring is what the user aims at, so the ring is what
    // has to be hit-tested - and a tap that misses every ring has to be treated as
    // a new question rather than as a guess at the old one.

    @Test
    fun aRingIsAlwaysBigEnoughToTap() {
        // A pad that is a dot at this zoom still gets a ring a fingertip can find.
        assertTrue("min ring radius", PadSnap.ringPx(0f, 0.1f) >= 14f)
        assertEquals("the ring sits outside the pad", 106.0, PadSnap.ringPx(100f, 1f).toDouble(), 0.01)
    }

    @Test
    fun tappingARingSelectsItsPad() {
        val pins = intArrayOf(7, 9)
        val cx = floatArrayOf(100f, 200f)
        val cy = floatArrayOf(100f, 100f)
        val ring = floatArrayOf(20f, 20f)
        assertEquals("on ring 1", 9, PadSnap.pickAt(pins, cx, cy, ring, 200f, 120f, slopPx = 26f))
        assertEquals("on ring 2", 7, PadSnap.pickAt(pins, cx, cy, ring, 80f, 100f, slopPx = 26f))
        assertEquals("inside a ring counts too", 7,
            PadSnap.pickAt(pins, cx, cy, ring, 100f, 100f, slopPx = 26f))
    }

    @Test
    fun aTapFarFromEveryRingIsANewQuestion() {
        val pins = intArrayOf(7)
        val cx = floatArrayOf(100f)
        val cy = floatArrayOf(100f)
        val ring = floatArrayOf(20f)
        assertEquals(-1, PadSnap.pickAt(pins, cx, cy, ring, 160f, 100f, slopPx = 26f))
        assertEquals(-1, PadSnap.pickAt(IntArray(0), FloatArray(0), FloatArray(0), FloatArray(0),
            100f, 100f, slopPx = 26f))
    }

    @Test
    fun aRingOnALargePadIsTappedNotItsCentre() {
        // A 200 px ring. A hit test measured from the pad's centre would report
        // nothing at all where the user just pointed, because the centre is two
        // hundred pixels from the line they aimed at.
        val pins = intArrayOf(3, 4)
        val cx = floatArrayOf(0f, 200f)
        val cy = floatArrayOf(0f, 0f)
        val ring = floatArrayOf(200f, 14f)
        assertEquals("on the far side of the big ring", 3,
            PadSnap.pickAt(pins, cx, cy, ring, 0f, 200f, slopPx = 26f))
        assertEquals("in the middle of the big pad", 3,
            PadSnap.pickAt(pins, cx, cy, ring, 0f, 0f, slopPx = 26f))
        assertEquals("a small pad on that line still wins its own ring", 4,
            PadSnap.pickAt(pins, cx, cy, ring, 214f, 0f, slopPx = 26f))
    }
}
