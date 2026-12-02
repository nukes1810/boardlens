package com.coppertrace.viewer.core

/**
 * The smallest [BoardModel] that satisfies the constructor, shaped for tests that
 * care about pin geometry.
 *
 * It lives in one place because the constructor takes forty-odd arguments: a test
 * file that carries its own copy of this is a test file that quietly drifts out of
 * step when a table is added.
 */
fun pinBoard(
    x: FloatArray,
    y: FloatArray,
    diameter: FloatArray = FloatArray(x.size) { 1f },
    padW: FloatArray = FloatArray(x.size),
    padH: FloatArray = FloatArray(x.size),
    padRot: FloatArray = FloatArray(x.size),
    flags: IntArray = IntArray(x.size),
    components: Int = 1,
    nets: Int = 1,
    unitsPerMm: Float = 1f,
): BoardModel {
    val pins = x.size
    require(y.size == pins && diameter.size == pins && padW.size == pins &&
        padH.size == pins && padRot.size == pins && flags.size == pins) {
        "every pin table must be the same length"
    }
    return BoardModel(
        formatName = "test",
        unitsPerMm = unitsPerMm,
        minX = 0, minY = 0, maxX = 100, maxY = 100,
        componentCount = components,
        compName = IntArray(components),
        compMfg = IntArray(components),
        compPinCount = IntArray(components),
        compType = IntArray(components),
        compFlags = IntArray(components),
        compCenterX = FloatArray(components),
        compCenterY = FloatArray(components),
        compExpanse = FloatArray(components),
        compPoly = FloatArray(0),
        compPolyOffset = IntArray(components),
        compHullCount = IntArray(components),
        compMinX = FloatArray(components),
        compMinY = FloatArray(components),
        compMaxX = FloatArray(components),
        compMaxY = FloatArray(components),
        pinCount = pins,
        pinComp = IntArray(pins),
        pinNet = IntArray(pins),
        pinNumber = IntArray(pins),
        pinName = IntArray(pins),
        pinFlags = flags,
        pinX = x,
        pinY = y,
        pinDiameter = diameter,
        pinPadW = padW,
        pinPadH = padH,
        pinPadRot = padRot,
        netCount = nets,
        netName = IntArray(nets),
        netNumber = IntArray(nets),
        netPinCount = IntArray(nets),
        netFlags = IntArray(nets),
        outlinePoints = IntArray(0),
        outlineSegments = IntArray(0),
        strings = arrayOf(""),
    )
}
